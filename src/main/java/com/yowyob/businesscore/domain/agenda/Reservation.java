package com.yowyob.businesscore.domain.agenda;

import java.time.Instant;
import java.util.UUID;

/** Place prise sur l'agenda d'une application. {@code offreId} est vide pour une réservation sans offre (une table). */
public record Reservation(UUID id, UUID tenantId, UUID entrepriseId, UUID offreId, Instant debut, Instant fin, int places) {
}
