// application/usecase/rule/EvaluateurConditionN1.java
package com.yowyob.businesscore.application.usecase.rule;

import com.yowyob.businesscore.domain.port.internal.ContexteEvaluation;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.function.DoublePredicate;

/**
 * Évalue si une condition paramétrée (N1 — catalogue fermé) est satisfaite.
 * Format de condition : "TYPE_CONDITION:parametre=valeur[,parametre=valeur...]"
 * Exemples :
 *   "TOUJOURS_VRAI"
 *   "CATEGORIE_EGALE:valeur=medicament_prescription"
 *   "MONTANT_SUPERIEUR:seuil=1000"     (aussi MONTANT_INFERIEUR et MONTANT_AU_MOINS)
 *   "QUANTITE_SUPERIEURE:seuil=5"      (aussi QUANTITE_INFERIEURE et QUANTITE_AU_MOINS)
 * Pour l'effet AJUSTER, le paramètre facultatif "remise" donne la remise en pourcentage :
 *   "MONTANT_AU_MOINS:seuil=20000,remise=10"
 */
@Component
public class EvaluateurConditionN1 {

    private static final BigDecimal CENT = BigDecimal.valueOf(100);

    public boolean satisfait(String condition, ContexteEvaluation ctx) {
        if (condition == null || condition.isBlank()) return false;

        String[] parts = condition.split(":", 2);
        String type = parts[0].trim();
        String params = parts.length > 1 ? parts[1] : "";

        return switch (type) {
            case "TOUJOURS_VRAI" -> true;

            case "CATEGORIE_EGALE" -> {
                String attendu = extraireParam(params, "valeur");
                Object valeur = ctx.get("categorie");
                yield attendu != null && attendu.equals(String.valueOf(valeur));
            }

            case "MONTANT_SUPERIEUR" -> comparer(ctx.get("montant"), params, ecart -> ecart > 0);
            case "MONTANT_INFERIEUR" -> comparer(ctx.get("montant"), params, ecart -> ecart < 0);
            case "MONTANT_AU_MOINS" -> comparer(ctx.get("montant"), params, ecart -> ecart >= 0);
            case "QUANTITE_SUPERIEURE" -> comparer(ctx.get("quantite"), params, ecart -> ecart > 0);
            case "QUANTITE_INFERIEURE" -> comparer(ctx.get("quantite"), params, ecart -> ecart < 0);
            case "QUANTITE_AU_MOINS" -> comparer(ctx.get("quantite"), params, ecart -> ecart >= 0);

            // Type inconnu au N1 : non applicable (N2 gérera)
            default -> false;
        };
    }

    /** Remise en pourcentage portée par la condition d'une règle AJUSTER, ou null. */
    public BigDecimal remise(String condition) {
        BigDecimal remise = nombre(condition, "remise");
        return remise == null || remise.signum() <= 0 || remise.compareTo(CENT) > 0 ? null : remise;
    }

    /** Explication lisible d'un refus, ou null si la condition n'a pas de formulation dédiée. */
    public String motifDeRefus(String condition) {
        BigDecimal seuil = nombre(condition, "seuil");
        if (seuil == null) {
            return null;
        }
        String valeur = NumberFormat.getIntegerInstance(Locale.FRANCE).format(seuil).replaceAll("\\p{Z}", " ");
        return switch (condition.split(":", 2)[0].trim()) {
            case "MONTANT_INFERIEUR" -> "Montant minimum : " + valeur;
            case "MONTANT_SUPERIEUR" -> "Montant maximum : " + valeur;
            case "QUANTITE_INFERIEURE" -> "Quantité minimum : " + valeur;
            case "QUANTITE_SUPERIEURE" -> "Quantité maximum : " + valeur;
            default -> null;
        };
    }

    private BigDecimal nombre(String condition, String cle) {
        if (condition == null || !condition.contains(":")) {
            return null;
        }
        String valeur = extraireParam(condition.split(":", 2)[1], cle);
        try {
            return valeur == null ? null : new BigDecimal(valeur);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean comparer(Object valeur, String params, DoublePredicate attendu) {
        String seuil = extraireParam(params, "seuil");
        return seuil != null && valeur != null && attendu.test(toDouble(valeur) - Double.parseDouble(seuil));
    }

    private String extraireParam(String params, String cle) {
        for (String token : params.split(",")) {
            String[] kv = token.split("=", 2);
            if (kv.length == 2 && kv[0].trim().equals(cle)) {
                return kv[1].trim();
            }
        }
        return null;
    }

    private double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        return Double.parseDouble(o.toString());
    }
}