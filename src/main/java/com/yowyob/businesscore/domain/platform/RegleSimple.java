package com.yowyob.businesscore.domain.platform;

import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.domain.rule.RegleMetier;
import com.yowyob.businesscore.domain.shared.Effet;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Règle métier telle qu'un commerçant la règle : une phrase et un ou deux nombres. Elle se traduit dans les
 * deux sens vers une {@link RegleMetier} ; une règle écrite dans la console et qui n'entre dans aucune de
 * ces phrases apparaît comme {@link Type#AVANCEE}.
 */
public record RegleSimple(UUID id, Type type, OperationModele operation, BigDecimal seuil, BigDecimal remise,
                          String condition) {

    public enum Type {
        MONTANT_MINIMUM(Effet.BLOQUER, "MONTANT_INFERIEUR", false),
        MONTANT_MAXIMUM(Effet.BLOQUER, "MONTANT_SUPERIEUR", false),
        QUANTITE_MAXIMUM(Effet.BLOQUER, "QUANTITE_SUPERIEURE", false),
        REMISE_MONTANT(Effet.AJUSTER, "MONTANT_AU_MOINS", true),
        REMISE_QUANTITE(Effet.AJUSTER, "QUANTITE_AU_MOINS", true),
        ALERTE_MONTANT(Effet.ALERTER, "MONTANT_AU_MOINS", false),
        AVANCEE(null, null, false);

        private final Effet effet;
        private final String condition;
        private final boolean avecRemise;

        Type(Effet effet, String condition, boolean avecRemise) {
            this.effet = effet;
            this.condition = condition;
            this.avecRemise = avecRemise;
        }

        public Effet effet() {
            return effet;
        }
    }

    private static final Pattern LECTURE = Pattern.compile("([A-Z_]+):seuil=(\\d+(?:\\.\\d+)?)(?:,remise=(\\d+(?:\\.\\d+)?))?");

    /** Valide la saisie et construit la condition du moteur. */
    public static RegleSimple saisir(Type type, OperationModele operation, BigDecimal seuil, BigDecimal remise) {
        if (type == null || type == Type.AVANCEE) {
            throw ProblemException.badRequest("Type de règle inconnu.");
        }
        if (operation == null || operation == OperationModele.DEVIS) {
            throw ProblemException.badRequest("Une règle porte sur les commandes ou sur les réservations.");
        }
        if (seuil == null || seuil.signum() <= 0) {
            throw ProblemException.badRequest("Le seuil doit être un nombre positif.");
        }
        if (type.avecRemise && (remise == null || remise.signum() <= 0 || remise.compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw ProblemException.badRequest("La remise doit être comprise entre 0 et 100 %.");
        }
        String condition = type.condition + ":seuil=" + seuil.stripTrailingZeros().toPlainString()
                + (type.avecRemise ? ",remise=" + remise.stripTrailingZeros().toPlainString() : "");
        return new RegleSimple(null, type, operation, seuil, type.avecRemise ? remise : null, condition);
    }

    public static RegleSimple depuis(RegleMetier regle) {
        OperationModele operation = Arrays.stream(OperationModele.values())
                .filter(o -> o.declencheur() == regle.getDeclencheur()).findFirst().orElse(null);
        Matcher lecture = LECTURE.matcher(regle.getCondition().replace(" ", ""));
        if (lecture.matches()) {
            BigDecimal remise = lecture.group(3) == null ? null : new BigDecimal(lecture.group(3));
            for (Type type : Type.values()) {
                if (type.effet == regle.getEffet() && lecture.group(1).equals(type.condition)
                        && type.avecRemise == (remise != null)) {
                    return new RegleSimple(regle.getId(), type, operation, new BigDecimal(lecture.group(2)), remise,
                            regle.getCondition());
                }
            }
        }
        return new RegleSimple(regle.getId(), Type.AVANCEE, operation, null, null,
                regle.getEffet() + " si " + regle.getCondition());
    }
}
