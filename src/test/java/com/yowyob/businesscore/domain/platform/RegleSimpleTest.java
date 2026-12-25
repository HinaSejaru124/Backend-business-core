package com.yowyob.businesscore.domain.platform;

import com.yowyob.businesscore.domain.rule.RegleMetier;
import com.yowyob.businesscore.domain.shared.Declencheur;
import com.yowyob.businesscore.domain.shared.Effet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RegleSimpleTest {

    @ParameterizedTest
    @EnumSource(value = RegleSimple.Type.class, mode = EnumSource.Mode.EXCLUDE, names = "AVANCEE")
    @DisplayName("une règle saisie puis relue depuis le moteur est la même")
    void aller_retour(RegleSimple.Type type) {
        RegleSimple saisie = RegleSimple.saisir(type, OperationModele.RESERVATION, new BigDecimal("2500.50"), new BigDecimal("12.5"));

        RegleSimple relue = RegleSimple.depuis(regle(Declencheur.AVANT_RESERVATION, saisie.condition(), type.effet()));

        assertThat(relue.type()).isEqualTo(type);
        assertThat(relue.operation()).isEqualTo(OperationModele.RESERVATION);
        assertThat(relue.seuil()).isEqualByComparingTo("2500.50");
        if (type == RegleSimple.Type.REMISE_MONTANT || type == RegleSimple.Type.REMISE_QUANTITE) {
            assertThat(relue.remise()).isEqualByComparingTo("12.5");
        } else {
            assertThat(relue.remise()).isNull();
        }
    }

    @Test
    @DisplayName("une règle écrite dans la console et hors catalogue s'affiche sans être modifiable")
    void regle_avancee() {
        assertThat(RegleSimple.depuis(regle(Declencheur.AVANT_VENTE, "CATEGORIE_EGALE:valeur=ALCOOL", Effet.BLOQUER)).type())
                .isEqualTo(RegleSimple.Type.AVANCEE);
        // Même condition qu'une règle simple, mais autre effet : ce n'est pas la même phrase.
        assertThat(RegleSimple.depuis(regle(Declencheur.AVANT_VENTE, "MONTANT_INFERIEUR:seuil=5", Effet.EXIGER)).type())
                .isEqualTo(RegleSimple.Type.AVANCEE);
    }

    private static RegleMetier regle(Declencheur declencheur, String condition, Effet effet) {
        return new RegleMetier(UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID(), declencheur, condition, effet, List.of());
    }
}
