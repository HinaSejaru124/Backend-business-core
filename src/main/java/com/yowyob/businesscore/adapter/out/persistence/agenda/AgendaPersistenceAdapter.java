package com.yowyob.businesscore.adapter.out.persistence.agenda;

import com.yowyob.businesscore.domain.agenda.Occupation;
import com.yowyob.businesscore.domain.agenda.PlageOuverture;
import com.yowyob.businesscore.domain.agenda.Reservation;
import com.yowyob.businesscore.domain.agenda.spi.DepotAgenda;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Adapter R2DBC de l'agenda. La RLS isole le tenant, aucun filtre {@code tenant_id} n'est écrit ici. */
@Component
public class AgendaPersistenceAdapter implements DepotAgenda {

    private static final String CONFIRMEE = "CONFIRMEE";

    private final DatabaseClient db;
    private final TransactionalOperator transaction;

    public AgendaPersistenceAdapter(DatabaseClient db, ReactiveTransactionManager transactionManager) {
        this.db = db;
        this.transaction = TransactionalOperator.create(transactionManager);
    }

    @Override
    public Flux<PlageOuverture> plages(UUID entrepriseId) {
        return db.sql("""
                        SELECT jour, debut, fin, pas_minutes, places FROM agenda_plage
                        WHERE entreprise_id = :entreprise ORDER BY jour, debut""")
                .bind("entreprise", entrepriseId)
                .map((row, meta) -> new PlageOuverture(
                        DayOfWeek.of(row.get("jour", Integer.class)),
                        row.get("debut", LocalTime.class), row.get("fin", LocalTime.class),
                        row.get("pas_minutes", Integer.class), row.get("places", Integer.class)))
                .all();
    }

    @Override
    public Mono<Void> remplacerPlages(UUID tenantId, UUID entrepriseId, List<PlageOuverture> plages) {
        Mono<Void> vider = db.sql("DELETE FROM agenda_plage WHERE entreprise_id = :entreprise")
                .bind("entreprise", entrepriseId).then();
        Mono<Void> remplir = Flux.fromIterable(plages).concatMap(p -> db.sql("""
                        INSERT INTO agenda_plage (id, tenant_id, entreprise_id, jour, debut, fin, pas_minutes, places)
                        VALUES (:id, :tenant, :entreprise, :jour, :debut, :fin, :pas, :places)""")
                .bind("id", UUID.randomUUID()).bind("tenant", tenantId).bind("entreprise", entrepriseId)
                .bind("jour", p.jour().getValue()).bind("debut", p.debut()).bind("fin", p.fin())
                .bind("pas", p.pasMinutes()).bind("places", p.places())
                .then()).then();
        return transaction.transactional(vider.then(remplir));
    }

    @Override
    public Flux<Occupation> occupations(UUID entrepriseId, Instant debut, Instant fin) {
        return db.sql("""
                        SELECT debut, fin, places FROM reservation
                        WHERE entreprise_id = :entreprise AND statut = 'CONFIRMEE' AND debut < :fin AND fin > :debut""")
                .bind("entreprise", entrepriseId).bind("debut", debut).bind("fin", fin)
                .map((row, meta) -> new Occupation(row.get("debut", Instant.class), row.get("fin", Instant.class),
                        row.get("places", Integer.class)))
                .all();
    }

    @Override
    public Mono<Boolean> reserver(Reservation r, int capacite) {
        // Le verrou consultatif met en file les demandes d'une même application. Le comptage est une autre
        // requête : elle voit donc les réservations validées pendant l'attente.
        Mono<Boolean> prise = db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:cle, 0))")
                .bind("cle", "agenda:" + r.entrepriseId()).then()
                .then(occupations(r.entrepriseId(), r.debut(), r.fin()).collectList())
                .flatMap(prises -> Occupation.maximum(prises, r.debut(), r.fin()) + r.places() > capacite
                        ? Mono.just(false)
                        : inserer(r).thenReturn(true));
        return transaction.transactional(prise);
    }

    private Mono<Void> inserer(Reservation r) {
        DatabaseClient.GenericExecuteSpec requete = db.sql("""
                        INSERT INTO reservation (id, tenant_id, entreprise_id, offre_id, debut, fin, places, statut)
                        VALUES (:id, :tenant, :entreprise, :offre, :debut, :fin, :places, :statut)""")
                .bind("id", r.id()).bind("tenant", r.tenantId()).bind("entreprise", r.entrepriseId())
                .bind("debut", r.debut()).bind("fin", r.fin()).bind("places", r.places()).bind("statut", CONFIRMEE);
        return (r.offreId() == null ? requete.bindNull("offre", UUID.class) : requete.bind("offre", r.offreId())).then();
    }

    @Override
    public Mono<Boolean> annuler(UUID entrepriseId, UUID reservationId) {
        return db.sql("""
                        UPDATE reservation SET statut = 'ANNULEE', annulee_le = now()
                        WHERE id = :id AND entreprise_id = :entreprise AND statut = 'CONFIRMEE'""")
                .bind("id", reservationId).bind("entreprise", entrepriseId)
                .fetch().rowsUpdated().map(n -> n > 0);
    }
}
