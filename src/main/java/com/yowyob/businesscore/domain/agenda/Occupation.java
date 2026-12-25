package com.yowyob.businesscore.domain.agenda;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/** Places prises par une réservation confirmée sur un intervalle de temps. */
public record Occupation(Instant debut, Instant fin, int places) {

    /**
     * Nombre de places prises au moment le plus chargé de l'intervalle. Le maximum est toujours atteint au
     * début de l'intervalle ou au début d'une réservation, il suffit donc de regarder ces instants.
     */
    public static int maximum(List<Occupation> occupations, Instant debut, Instant fin) {
        return Stream.concat(Stream.of(debut), occupations.stream().map(Occupation::debut)
                        .filter(t -> t.isAfter(debut) && t.isBefore(fin)))
                .mapToInt(t -> occupations.stream()
                        .filter(o -> !o.debut().isAfter(t) && o.fin().isAfter(t))
                        .mapToInt(Occupation::places).sum())
                .max().orElse(0);
    }
}
