package com.yowyob.businesscore.domain.agenda;

import com.yowyob.businesscore.application.error.ProblemException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgendaTest {

    private static final Instant T0 = Instant.parse("2026-12-28T08:00:00Z");

    @Test
    @DisplayName("les places prises se comptent au moment le plus chargé, pas en additionnant toute la plage")
    void moment_le_plus_charge() {
        // 8 h-9 h : 2 places ; 9 h-10 h : 3 places ; 9 h 30-10 h 30 : 1 place.
        List<Occupation> prises = List.of(occupation(0, 60, 2), occupation(60, 120, 3), occupation(90, 150, 1));

        assertThat(Occupation.maximum(prises, minute(0), minute(60))).isEqualTo(2);
        assertThat(Occupation.maximum(prises, minute(0), minute(150))).isEqualTo(4);
        assertThat(Occupation.maximum(prises, minute(120), minute(180))).isEqualTo(1);
        assertThat(Occupation.maximum(prises, minute(150), minute(180))).isZero();
        assertThat(Occupation.maximum(List.of(), minute(0), minute(60))).isZero();
    }

    @Test
    @DisplayName("une plage peut finir à minuit et n'accepte que ses propres créneaux")
    void plage_de_soiree() {
        PlageOuverture soiree = new PlageOuverture(DayOfWeek.FRIDAY, LocalTime.of(20, 0), LocalTime.MIDNIGHT, 60, 10);

        assertThat(soiree.accepte(23 * 60, 60)).isTrue();
        assertThat(soiree.accepte(23 * 60, 90)).isFalse();
        assertThat(soiree.accepte(20 * 60 + 30, 60)).isFalse();
        assertThat(soiree.chevauche(new PlageOuverture(DayOfWeek.FRIDAY, LocalTime.of(12, 0), LocalTime.of(20, 0), 60, 1))).isFalse();
        assertThatThrownBy(() -> new PlageOuverture(DayOfWeek.FRIDAY, LocalTime.of(20, 0), LocalTime.of(19, 0), 60, 1))
                .isInstanceOf(ProblemException.class);
    }

    private static Occupation occupation(int debut, int fin, int places) {
        return new Occupation(minute(debut), minute(fin), places);
    }

    private static Instant minute(int m) {
        return T0.plusSeconds(m * 60L);
    }
}
