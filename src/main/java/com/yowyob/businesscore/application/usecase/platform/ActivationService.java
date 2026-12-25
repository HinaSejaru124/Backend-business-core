package com.yowyob.businesscore.application.usecase.platform;

import com.yowyob.businesscore.adapter.out.persistence.developer.DeveloperAccountRepository;
import com.yowyob.businesscore.application.context.BusinessContext;
import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.application.usecase.access.ResoudreDeveloppeurCourant;
import com.yowyob.businesscore.application.usecase.agenda.AgendaService;
import com.yowyob.businesscore.application.usecase.businesstype.TypeMetierService;
import com.yowyob.businesscore.application.usecase.businesstype.VersionTypeService;
import com.yowyob.businesscore.application.usecase.enterprise.EntrepriseService;
import com.yowyob.businesscore.application.usecase.enterprise.OrganisationProvisioningService;
import com.yowyob.businesscore.application.usecase.enterprise.OrganisationProvisioningService.RefsKernel;
import com.yowyob.businesscore.application.usecase.operation.DeclarerOperationService;
import com.yowyob.businesscore.application.usecase.operation.EtapeDeclaration;
import com.yowyob.businesscore.domain.businesstype.VersionType;
import com.yowyob.businesscore.domain.enterprise.Entreprise;
import com.yowyob.businesscore.domain.enterprise.spi.DepotEntreprise;
import com.yowyob.businesscore.domain.platform.Activation;
import com.yowyob.businesscore.domain.platform.ModeleMetier;
import com.yowyob.businesscore.domain.platform.OperationModele;
import com.yowyob.businesscore.domain.platform.spi.DepotPlateforme;
import com.yowyob.businesscore.domain.port.internal.HorlogeSysteme;
import com.yowyob.businesscore.domain.port.out.PersisterEntreprise;
import com.yowyob.businesscore.domain.shared.CycleVie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Use case — ouvrir l'activité d'une organisation depuis la plateforme maîtresse (Business Book).
 *
 * <p>Un {@link ModeleMetier} est copié dans l'espace du commerçant : type métier, version publiée,
 * opérations, application, agenda. Le commerçant n'a donc rien à programmer, mais il possède un vrai type
 * métier qu'il peut ouvrir et faire évoluer dans la console.
 *
 * <p>La propriété de l'organisation est vérifiée auprès du kernel avec le jeton du commerçant. Tout est
 * ensuite écrit dans une seule transaction : une activation interrompue ne laisse rien derrière elle, et
 * une activation répétée renvoie l'existante.
 */
@Service
public class ActivationService {

    private static final Logger log = LoggerFactory.getLogger(ActivationService.class);

    private final DepotPlateforme plateforme;
    private final DepotEntreprise depotEntreprise;
    private final PersisterEntreprise kernel;
    private final OrganisationProvisioningService provisioning;
    private final TypeMetierService types;
    private final VersionTypeService versions;
    private final DeclarerOperationService operations;
    private final EntrepriseService entreprises;
    private final AgendaService agenda;
    private final ResoudreDeveloppeurCourant developpeurCourant;
    private final DeveloperAccountRepository developpeurs;
    private final HorlogeSysteme horloge;
    private final TransactionalOperator transaction;

    public ActivationService(DepotPlateforme plateforme, DepotEntreprise depotEntreprise,
                             PersisterEntreprise kernel, OrganisationProvisioningService provisioning,
                             TypeMetierService types, VersionTypeService versions,
                             DeclarerOperationService operations, EntrepriseService entreprises,
                             AgendaService agenda, ResoudreDeveloppeurCourant developpeurCourant,
                             DeveloperAccountRepository developpeurs, HorlogeSysteme horloge,
                             ReactiveTransactionManager transactionManager) {
        this.plateforme = plateforme;
        this.depotEntreprise = depotEntreprise;
        this.kernel = kernel;
        this.provisioning = provisioning;
        this.types = types;
        this.versions = versions;
        this.operations = operations;
        this.entreprises = entreprises;
        this.agenda = agenda;
        this.developpeurCourant = developpeurCourant;
        this.developpeurs = developpeurs;
        this.horloge = horloge;
        this.transaction = TransactionalOperator.create(transactionManager);
    }

    /** Activation et application qu'elle a créée. {@code nouvelle} est faux si elle existait déjà. */
    public record Resultat(Activation activation, Entreprise entreprise, boolean nouvelle) {
    }

    public Mono<Resultat> activer(UUID organizationId, String nom, ModeleMetier modele, BusinessContext ctx) {
        return existante(organizationId)
                .switchIfEmpty(Mono.defer(() -> verifierPropriete(organizationId)
                        .then(refsKernel(organizationId, nom))
                        .flatMap(refs -> preparerEspace(organizationId, nom)
                                .then(transaction.transactional(creer(refs, organizationId, nom, modele, ctx))))
                        // Deux clics simultanés : la clé unique n'en laisse passer qu'un, l'autre relit.
                        .onErrorResume(DataIntegrityViolationException.class,
                                e -> existante(organizationId).switchIfEmpty(Mono.error(e)))));
    }

    private Mono<Resultat> existante(UUID organizationId) {
        return plateforme.parOrganisation(organizationId)
                .flatMap(a -> depotEntreprise.trouverParId(a.entrepriseId()).map(e -> new Resultat(a, e, false)));
    }

    private Mono<Void> verifierPropriete(UUID organizationId) {
        return kernel.listerOrganisations()
                .onErrorMap(e -> !(e instanceof ProblemException), e -> ProblemException.badGateway(
                        "Le kernel ne répond pas, la propriété de l'organisation ne peut pas être vérifiée : "
                                + e.getMessage()))
                .flatMap(liste -> liste.stream().anyMatch(o -> organizationId.toString().equalsIgnoreCase(o.organizationId()))
                        ? Mono.<Void>empty()
                        : Mono.error(ProblemException.forbidden(
                                "Le kernel ne reconnaît pas cette organisation parmi les vôtres.")
                                .violatedRule("ORGANISATION_NON_POSSEDEE")));
    }

    /** Les références kernel servent aux ventes : absentes, l'activité fonctionne quand même sur la plateforme. */
    private Mono<RefsKernel> refsKernel(UUID organizationId, String nom) {
        return provisioning.rattacherExistante(organizationId, nom)
                .onErrorResume(e -> {
                    log.warn("Références kernel non résolues pour l'organisation {} : {}", organizationId, e.getMessage());
                    return Mono.empty();
                })
                .defaultIfEmpty(new RefsKernel(null, organizationId, null));
    }

    /** Prépare la console : le compte existe et s'ouvre directement sur la première entreprise activée. */
    private Mono<Void> preparerEspace(UUID organizationId, String nom) {
        return developpeurCourant.id()
                .flatMap(developpeurs::findById)
                .filter(compte -> compte.getEntrepriseOrganizationId() == null)
                .flatMap(compte -> {
                    compte.setEntrepriseOrganizationId(organizationId);
                    compte.setEntrepriseNom(nom);
                    return developpeurs.save(compte);
                })
                .then();
    }

    private Mono<Resultat> creer(RefsKernel refs, UUID organizationId, String nom, ModeleMetier modele, BusinessContext ctx) {
        String code = modele.name() + "-" + UUID.randomUUID().toString().substring(0, 8);
        String nomType = modele.nom() + " · " + nom;
        return types.creer(code, nomType.substring(0, Math.min(nomType.length(), 255)), null, null, ctx)
                .flatMap(type -> types.publier(type.id(), ctx))
                .flatMap(type -> versions.creerVersion(type.id(), ctx))
                .flatMap(version -> Flux.fromIterable(modele.operations())
                        .concatMap(op -> declarer(version, op, ctx))
                        .then(versions.publierVersion(version.typeMetierId(), version.numero(), ctx)))
                .flatMap(version -> entreprises.enregistrerNouvelle(version, refs, nom, ctx))
                .flatMap(entreprise -> agenda.definirPlages(ctx.tenantId(), entreprise.id(), modele.agendaDeDepart())
                        .then(plateforme.enregistrer(new Activation(entreprise.id(), ctx.tenantId(),
                                organizationId, modele, horloge.maintenant())))
                        .map(activation -> new Resultat(activation, entreprise, true)));
    }

    private Mono<Void> declarer(VersionType version, OperationModele op, BusinessContext ctx) {
        List<EtapeDeclaration> etapes = IntStream.range(0, op.etapes().size())
                .mapToObj(i -> new EtapeDeclaration(i + 1, op.etapes().get(i))).toList();
        return operations.declarer(version.typeMetierId(), version.numero(), op.nom(), null,
                op.declencheur(), false, etapes, ctx).then();
    }

    /** Application ouverte par la plateforme pour ce tenant ; 404 pour toute autre, même du même tenant. */
    public Mono<Resultat> trouver(UUID entrepriseId) {
        return plateforme.parEntreprise(entrepriseId)
                .flatMap(a -> depotEntreprise.trouverParId(a.entrepriseId()).map(e -> new Resultat(a, e, false)))
                .switchIfEmpty(Mono.error(ProblemException.notFound(
                        "Aucune activité ouverte par la plateforme pour l'application " + entrepriseId)));
    }

    /**
     * Met l'activité en pause ou la reprend. L'organisation du kernel n'est pas touchée : suspendre les
     * commandes en ligne ne suspend pas l'entreprise.
     */
    public Mono<Resultat> changerCycleVie(UUID entrepriseId, CycleVie cible) {
        if (cible == CycleVie.FERMEE) {
            return Mono.error(ProblemException.badRequest("Pour fermer l'activité, supprimez l'activation."));
        }
        return trouver(entrepriseId).flatMap(r -> depotEntreprise.sauvegarder(r.entreprise().changerCycleVie(cible))
                .map(e -> new Resultat(r.activation(), e, false)));
    }

    /**
     * Ferme l'activité. Rien n'est effacé : traces, réservations et offres restent attachées à l'application
     * fermée, et une nouvelle activation repart d'une application neuve.
     */
    public Mono<Void> desactiver(UUID entrepriseId) {
        return trouver(entrepriseId).flatMap(r -> transaction.transactional(plateforme.supprimer(entrepriseId)
                .then(depotEntreprise.sauvegarder(r.entreprise().changerCycleVie(CycleVie.FERMEE)))
                .then()));
    }
}
