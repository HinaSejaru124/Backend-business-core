package com.yowyob.businesscore.domain.agenda;

import java.time.OffsetDateTime;

/** Créneau proposé à la réservation, avec les places encore libres. */
public record Creneau(OffsetDateTime debut, OffsetDateTime fin, int placesLibres) {
}
