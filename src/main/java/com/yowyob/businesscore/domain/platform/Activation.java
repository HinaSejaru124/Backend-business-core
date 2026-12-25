package com.yowyob.businesscore.domain.platform;

import java.time.Instant;
import java.util.UUID;

/**
 * Lien entre une organisation du kernel présente sur la plateforme (Business Book) et l'application
 * Business Core qui fait tourner son activité.
 */
public record Activation(UUID entrepriseId, UUID tenantId, UUID organizationId, ModeleMetier modele, Instant activeeLe) {
}
