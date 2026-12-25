// application/usecase/rule/EvaluateurDeRegleN1.java
package com.yowyob.businesscore.application.usecase.rule;

import com.yowyob.businesscore.application.saga.Valeurs;
import com.yowyob.businesscore.domain.port.internal.ContexteEvaluation;
import com.yowyob.businesscore.domain.port.internal.EffetAAppliquer;
import com.yowyob.businesscore.domain.port.internal.EvaluateurDeRegle;
import com.yowyob.businesscore.domain.port.out.RegistreDeRegles;
import com.yowyob.businesscore.domain.port.out.RegleChargee;
import com.yowyob.businesscore.domain.shared.Declencheur;
import com.yowyob.businesscore.domain.shared.Effet;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Niveau 1 : catalogue fermé de conditions/effets paramétrées.
 * Qualifié "evaluateurN1" pour coexister avec une future impl N2 sans réécriture.
 */
@Component("evaluateurN1")
public class EvaluateurDeRegleN1 implements EvaluateurDeRegle {

    private static final BigDecimal CENT = BigDecimal.valueOf(100);

    private final RegistreDeRegles registre;
    private final EvaluateurConditionN1 evaluateurCondition;

    public EvaluateurDeRegleN1(RegistreDeRegles registre,
                                EvaluateurConditionN1 evaluateurCondition) {
        this.registre = registre;
        this.evaluateurCondition = evaluateurCondition;
    }

    /**
     * Pipeline réactif en trois temps : <b>charger</b> les règles du déclencheur (Type + locales),
     * <b>filtrer</b> celles dont la condition N1 est satisfaite par le contexte, puis <b>convertir</b>
     * chaque règle retenue en effet à appliquer. Une règle non satisfaite ne produit aucun effet.
     */
    @Override
    public Flux<EffetAAppliquer> evaluer(Declencheur declencheur, ContexteEvaluation contexte) {
        // entrepriseId / versionTypeId facultatifs : transmis dans les valeurs, en UUID ou en String.
        UUID entrepriseId = versUuid(contexte.get("entrepriseId"));
        UUID versionTypeId = versUuid(contexte.get("versionTypeId"));

        return registre.chargerPourDeclencheur(entrepriseId, versionTypeId, declencheur)
                .filter(regle -> evaluateurCondition.satisfait(regle.condition(), contexte))
                .map(regle -> toEffet(regle, contexte));
    }

    private static UUID versUuid(Object valeur) {
        if (valeur instanceof UUID u) {
            return u;
        }
        return valeur != null ? UUID.fromString(valeur.toString()) : null;
    }

    private EffetAAppliquer toEffet(RegleChargee regle, ContexteEvaluation contexte) {
        BigDecimal montant = Valeurs.versDecimal(contexte.get("montant"));
        BigDecimal remise = regle.effet() == Effet.AJUSTER ? evaluateurCondition.remise(regle.condition()) : null;
        if (remise != null && montant != null) {
            // Remise chiffrée : l'étape EVALUER_REGLES applique la nouvelle valeur au montant.
            BigDecimal nouveau = montant.multiply(CENT.subtract(remise)).divide(CENT, 0, RoundingMode.HALF_UP);
            return new EffetAAppliquer(regle.effet(), regle.id(),
                    "Remise de " + remise.stripTrailingZeros().toPlainString().replace('.', ',') + " %",
                    Map.of("ancienneValeur", montant, "nouvelleValeur", nouveau, "remisePourcent", remise));
        }
        if (regle.effet() == Effet.AJUSTER) {
            // AJUSTER : on trace ancienne valeur dans les détails
            Object ancienne = contexte.get("valeurCible");
            return new EffetAAppliquer(
                    regle.effet(),
                    regle.id(),
                    "Valeur ajustée automatiquement",
                    Map.of("ancienneValeur", ancienne != null ? ancienne : "N/A")
            );
        }
        if (regle.effet() == Effet.DEROGER) {
            // DEROGER : on transmet les rôles habilités et le motif au gestionnaire d'effets.
            Map<String, Object> details = new HashMap<>();
            details.put("rolesAutorisesADeroger", regle.rolesAutorisesADeroger());
            Object motif = contexte.get("motif");
            if (motif != null) {
                details.put("motif", motif);
            }
            return new EffetAAppliquer(regle.effet(), regle.id(), descriptionEffet(regle.effet()), details);
        }
        String motif = regle.effet().estBloquant() ? evaluateurCondition.motifDeRefus(regle.condition()) : null;
        return new EffetAAppliquer(regle.effet(), regle.id(),
                motif != null ? motif : descriptionEffet(regle.effet()), Map.of());
    }

    private String descriptionEffet(Effet effet) {
        return switch (effet) {
            case BLOQUER  -> "Opération refusée par une règle métier";
            case EXIGER   -> "Un document est requis avant de continuer";
            case VALIDER  -> "Une approbation est requise avant de continuer";
            case AJUSTER  -> "Une valeur a été corrigée automatiquement";
            case ALERTER  -> "Une alerte a été émise";
            case DEROGER  -> "Dérogation appliquée avec motif archivé";
        };
    }
}