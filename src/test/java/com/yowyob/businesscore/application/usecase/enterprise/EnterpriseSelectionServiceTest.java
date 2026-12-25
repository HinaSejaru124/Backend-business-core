package com.yowyob.businesscore.application.usecase.enterprise;

import com.yowyob.businesscore.adapter.out.persistence.developer.DeveloperAccountEntity;
import com.yowyob.businesscore.adapter.out.persistence.developer.DeveloperAccountRepository;
import com.yowyob.businesscore.application.context.BusinessContext;
import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.domain.port.out.OrganisationAccessible;
import com.yowyob.businesscore.domain.port.out.PersisterEntreprise;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Choix de l'entreprise d'un développeur : seulement parmi celles que le kernel lui reconnaît. */
class EnterpriseSelectionServiceTest {

    private final UUID salon = UUID.randomUUID();
    private final UUID boutique = UUID.randomUUID();
    private final DeveloperAccountRepository developpeurs = mock(DeveloperAccountRepository.class);
    private final PersisterEntreprise kernel = mock(PersisterEntreprise.class);
    private final BusinessContext ctx = mock(BusinessContext.class);
    private final DeveloperAccountEntity dev = new DeveloperAccountEntity();
    private final EnterpriseSelectionService service =
            new EnterpriseSelectionService(developpeurs, kernel, mock(OrganisationProvisioningService.class));

    @BeforeEach
    void preparer() {
        when(developpeurs.findByKernelTenantId(any())).thenReturn(Mono.just(dev));
        when(developpeurs.save(any())).thenAnswer(appel -> Mono.just(appel.getArgument(0)));
        when(kernel.listerOrganisations()).thenReturn(Mono.just(List.of(
                new OrganisationAccessible(salon.toString(), "SALON", "Salon Belle Étoile", null),
                new OrganisationAccessible(boutique.toString(), "BOUTIQUE", "Alimentation du Lac", null))));
    }

    @Test
    void choisir_une_de_ses_organisations_retient_le_nom_du_kernel() {
        StepVerifier.create(service.selectionner(ctx, salon)).assertNext(s -> {
            assertThat(s.etat()).isEqualTo("DEFINIE");
            assertThat(s.nom()).isEqualTo("Salon Belle Étoile");
        }).verifyComplete();
        assertThat(dev.getEntrepriseOrganizationId()).isEqualTo(salon);
    }

    @Test
    void choisir_l_organisation_d_un_autre_est_refuse() {
        StepVerifier.create(service.selectionner(ctx, UUID.randomUUID()))
                .expectErrorSatisfies(e -> assertThat(e).isInstanceOf(ProblemException.class)
                        .hasMessageContaining("ne fait pas partie des vôtres"))
                .verify();
        verify(developpeurs, never()).save(any());
    }

    @Test
    void une_entreprise_fixee_n_interroge_le_kernel_que_pour_en_changer() {
        dev.setEntrepriseOrganizationId(salon);
        dev.setEntrepriseNom("Salon Belle Étoile");
        StepVerifier.create(service.status(ctx, false)).assertNext(s -> assertThat(s.options()).isEmpty()).verifyComplete();
        verify(kernel, never()).listerOrganisations();
        StepVerifier.create(service.status(ctx, true)).assertNext(s -> {
            assertThat(s.etat()).isEqualTo("DEFINIE");
            assertThat(s.options()).extracting(OrganisationAccessible::organizationId).containsExactly(boutique.toString());
        }).verifyComplete();
    }
}
