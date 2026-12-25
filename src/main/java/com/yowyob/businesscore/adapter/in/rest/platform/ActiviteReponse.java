package com.yowyob.businesscore.adapter.in.rest.platform;

import com.yowyob.businesscore.application.usecase.platform.ActivationService;
import com.yowyob.businesscore.application.usecase.platform.PlateformeService;
import com.yowyob.businesscore.domain.agenda.PlageOuverture;
import com.yowyob.businesscore.domain.enterprise.Entreprise;
import com.yowyob.businesscore.domain.platform.Activation;
import com.yowyob.businesscore.domain.platform.OperationModele;
import com.yowyob.businesscore.domain.platform.RegleSimple;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "Activité ouverte par la plateforme pour une organisation")
public record ActiviteReponse(
        @Schema(description = "Application Business Core") UUID id,
        UUID tenantId,
        UUID organizationId,
        String nom,
        @Schema(example = "BOUTIQUE") String modele,
        @Schema(example = "Boutique") String modeleNom,
        @Schema(allowableValues = {"ACTIVE", "SUSPENDUE", "FERMEE"}) String cycleVie,
        @Schema(description = "Opérations offertes par la version épinglée, celle par défaut d'abord",
                example = "[\"commande\",\"devis\"]")
        List<String> operations,
        List<Regle> regles,
        List<Plage> agenda,
        UUID typeId,
        int versionNumero,
        Instant activeeLe
) {

    static ActiviteReponse de(PlateformeService.Fiche f) {
        return de(f.activation(), f.entreprise(), f.operations(), f.regles(), f.agenda());
    }

    /** Juste après l'activation : les opérations et les horaires sont ceux du modèle, sans règle. */
    static ActiviteReponse de(ActivationService.Resultat r) {
        return de(r.activation(), r.entreprise(),
                r.activation().modele().operations().stream().map(OperationModele::nom).toList(),
                List.of(), r.activation().modele().agendaDeDepart());
    }

    private static ActiviteReponse de(Activation a, Entreprise e, List<String> operations, List<RegleSimple> regles,
                                      List<PlageOuverture> agenda) {
        return new ActiviteReponse(e.id(), a.tenantId(), a.organizationId(), e.nom(), a.modele().name(),
                a.modele().nom(), e.cycleVie().name(), operations, regles.stream().map(Regle::de).toList(),
                agenda.stream().map(Plage::de).toList(), e.typeMetierId(), e.numeroVersion(), a.activeeLe());
    }

    @Schema(description = "Plage hebdomadaire de réservation. Une fin à 00:00 signifie minuit.")
    public record Plage(
            @Schema(description = "1 = lundi … 7 = dimanche", example = "1") int jour,
            @Schema(example = "08:00") LocalTime debut,
            @Schema(example = "18:00") LocalTime fin,
            @Schema(description = "Durée d'un créneau, en minutes", example = "30") int pasMinutes,
            @Schema(description = "Réservations servies en même temps", example = "2") int places
    ) {
        static Plage de(PlageOuverture p) {
            return new Plage(p.jour().getValue(), p.debut(), p.fin(), p.pasMinutes(), p.places());
        }

        PlageOuverture versDomaine() {
            return new PlageOuverture(jour < 1 || jour > 7 ? null : DayOfWeek.of(jour), debut, fin, pasMinutes, places);
        }
    }

    @Schema(description = "Règle réglable par le commerçant. AVANCEE : écrite dans la console, non modifiable ici.")
    public record Regle(
            UUID id,
            RegleSimple.Type type,
            @Schema(example = "commande") String operation,
            BigDecimal seuil,
            @Schema(description = "Remise en pourcentage") BigDecimal remise,
            @Schema(description = "Condition telle que le moteur l'évalue", example = "MONTANT_INFERIEUR:seuil=2000")
            String condition
    ) {
        static Regle de(RegleSimple r) {
            return new Regle(r.id(), r.type(), r.operation() == null ? null : r.operation().nom(), r.seuil(),
                    r.remise(), r.condition());
        }
    }
}
