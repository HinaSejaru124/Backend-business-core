package com.yowyob.businesscore.application.saga.etape;

import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.application.saga.ClesContexte;
import com.yowyob.businesscore.application.saga.Valeurs;
import com.yowyob.businesscore.application.usecase.agenda.AgendaService;
import com.yowyob.businesscore.domain.port.internal.ContexteEtape;
import com.yowyob.businesscore.domain.port.internal.EtapeCompensable;
import com.yowyob.businesscore.domain.shared.TypeEtape;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;

/**
 * Étape {@code RESERVER_CRENEAU} — prend une place sur l'agenda de l'application. Compensable : si une
 * étape suivante échoue, la place est rendue.
 */
@Component
public class ReserverCreneauExecuteur implements EtapeCompensable {

    private final AgendaService agenda;

    public ReserverCreneauExecuteur(AgendaService agenda) {
        this.agenda = agenda;
    }

    @Override
    public TypeEtape typeSupporte() {
        return TypeEtape.RESERVER_CRENEAU;
    }

    @Override
    public Mono<ContexteEtape> executer(ContexteEtape contexte) {
        Object demande = contexte.get(ClesContexte.CRENEAU);
        if (demande == null) {
            return Mono.error(ProblemException.badRequest("creneau est requis pour réserver."));
        }
        OffsetDateTime debut;
        try {
            debut = OffsetDateTime.parse(demande.toString());
        } catch (DateTimeParseException e) {
            return Mono.error(ProblemException.badRequest(
                    "creneau attend une date et une heure ISO-8601, par exemple 2026-12-28T09:00:00+01:00."));
        }
        return agenda.reserver(
                        Valeurs.versUuid(contexte.get(ClesContexte.TENANT_ID)),
                        Valeurs.versUuid(contexte.get(ClesContexte.ENTREPRISE_ID)),
                        Valeurs.versUuid(contexte.get(ClesContexte.OFFRE_ID)),
                        debut, Valeurs.versEntier(contexte.get(ClesContexte.DUREE_MINUTES)),
                        Valeurs.versEntierOuDefaut(contexte.get(ClesContexte.QUANTITE), 1))
                .map(prise -> contexte
                        .avec(ClesContexte.RESERVATION_ID, prise.reservationId())
                        .avec(ClesContexte.CRENEAU, prise.debut().toString())
                        .avec(ClesContexte.CRENEAU_FIN, prise.fin().toString()));
    }

    @Override
    public Mono<Void> compenser(ContexteEtape contexte) {
        UUID reservationId = Valeurs.versUuid(contexte.get(ClesContexte.RESERVATION_ID));
        return reservationId == null ? Mono.empty()
                : agenda.annuler(Valeurs.versUuid(contexte.get(ClesContexte.ENTREPRISE_ID)), reservationId).then();
    }
}
