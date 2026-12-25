package com.yowyob.businesscore.domain.agenda.spi;

import com.yowyob.businesscore.domain.agenda.Occupation;
import com.yowyob.businesscore.domain.agenda.PlageOuverture;
import com.yowyob.businesscore.domain.agenda.Reservation;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Port de sortie — plages d'ouverture et réservations d'une application. La RLS isole le tenant. */
public interface DepotAgenda {

    Flux<PlageOuverture> plages(UUID entrepriseId);

    /** Remplace toute la semaine en une fois. */
    Mono<Void> remplacerPlages(UUID tenantId, UUID entrepriseId, List<PlageOuverture> plages);

    /** Réservations confirmées qui touchent l'intervalle. */
    Flux<Occupation> occupations(UUID entrepriseId, Instant debut, Instant fin);

    /**
     * Enregistre la réservation s'il reste assez de places, sinon renvoie {@code false}. Deux demandes
     * simultanées pour la dernière place sont départagées : une seule passe.
     */
    Mono<Boolean> reserver(Reservation reservation, int capacite);

    /** Libère les places. Renvoie {@code false} si la réservation n'existe pas ou est déjà annulée. */
    Mono<Boolean> annuler(UUID entrepriseId, UUID reservationId);
}
