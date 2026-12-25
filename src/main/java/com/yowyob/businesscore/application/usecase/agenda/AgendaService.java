package com.yowyob.businesscore.application.usecase.agenda;

import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.domain.agenda.Creneau;
import com.yowyob.businesscore.domain.agenda.Occupation;
import com.yowyob.businesscore.domain.agenda.PlageOuverture;
import com.yowyob.businesscore.domain.agenda.Reservation;
import com.yowyob.businesscore.domain.agenda.spi.DepotAgenda;
import com.yowyob.businesscore.domain.port.internal.HorlogeSysteme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Use case — horaires de réservation d'une application, créneaux libres, prise et annulation. */
@Service
public class AgendaService {

    /** On ne réserve pas au-delà : un agenda ouvert sans fin se remplit d'erreurs de saisie. */
    private static final int HORIZON_JOURS = 180;
    private static final int DUREE_MAX_MINUTES = 12 * 60;

    private final DepotAgenda depot;
    private final HorlogeSysteme horloge;
    private final ZoneId zone;

    public AgendaService(DepotAgenda depot, HorlogeSysteme horloge,
                         @Value("${businesscore.platform.zone:Africa/Douala}") ZoneId zone) {
        this.depot = depot;
        this.horloge = horloge;
        this.zone = zone;
    }

    public record Prise(UUID reservationId, OffsetDateTime debut, OffsetDateTime fin) {
    }

    public Flux<PlageOuverture> plages(UUID entrepriseId) {
        return depot.plages(entrepriseId);
    }

    /** Remplace la semaine. Deux plages du même jour ne peuvent pas se chevaucher. */
    public Mono<List<PlageOuverture>> definirPlages(UUID tenantId, UUID entrepriseId, List<PlageOuverture> plages) {
        List<PlageOuverture> triees = plages.stream()
                .sorted(Comparator.comparing(PlageOuverture::jour).thenComparing(PlageOuverture::minuteDebut)).toList();
        for (int i = 1; i < triees.size(); i++) {
            if (triees.get(i).chevauche(triees.get(i - 1))) {
                return Mono.error(ProblemException.badRequest("Deux plages se chevauchent le même jour, à partir de "
                        + triees.get(i).debut() + "."));
            }
        }
        return depot.remplacerPlages(tenantId, entrepriseId, triees).thenReturn(triees);
    }

    /** Créneaux du jour, passés exclus. Un créneau complet est renvoyé avec 0 place libre. */
    public Mono<List<Creneau>> creneaux(UUID entrepriseId, LocalDate jour, Integer dureeMinutes) {
        Instant maintenant = horloge.maintenant();
        LocalDate aujourdhui = maintenant.atZone(zone).toLocalDate();
        if (jour.isBefore(aujourdhui) || jour.isAfter(aujourdhui.plusDays(HORIZON_JOURS))) {
            return Mono.just(List.of());
        }
        Instant debutJour = jour.atStartOfDay(zone).toInstant();
        Instant finJour = jour.plusDays(1).atStartOfDay(zone).toInstant();
        return Mono.zip(
                depot.plages(entrepriseId).filter(p -> p.jour() == jour.getDayOfWeek()).collectList(),
                depot.occupations(entrepriseId, debutJour, finJour).collectList()
        ).map(t -> {
            List<Creneau> libres = new ArrayList<>();
            for (PlageOuverture plage : t.getT1()) {
                int duree = duree(dureeMinutes, plage);
                for (int m = plage.minuteDebut(); plage.accepte(m, duree); m += plage.pasMinutes()) {
                    ZonedDateTime debut = jour.atStartOfDay(zone).plusMinutes(m);
                    ZonedDateTime fin = debut.plusMinutes(duree);
                    if (debut.toInstant().isAfter(maintenant)) {
                        int prises = Occupation.maximum(t.getT2(), debut.toInstant(), fin.toInstant());
                        libres.add(new Creneau(debut.toOffsetDateTime(), fin.toOffsetDateTime(),
                                Math.max(0, plage.places() - prises)));
                    }
                }
            }
            return libres;
        });
    }

    public Mono<Prise> reserver(UUID tenantId, UUID entrepriseId, UUID offreId, OffsetDateTime demande,
                                Integer dureeMinutes, int places) {
        ZonedDateTime debut = demande.atZoneSameInstant(zone);
        Instant maintenant = horloge.maintenant();
        if (!debut.toInstant().isAfter(maintenant)) {
            return Mono.error(refus("Ce créneau est déjà passé.", "CRENEAU_PASSE"));
        }
        if (debut.toLocalDate().isAfter(maintenant.atZone(zone).toLocalDate().plusDays(HORIZON_JOURS))) {
            return Mono.error(refus("Les réservations sont ouvertes sur " + HORIZON_JOURS + " jours.", "CRENEAU_TROP_LOIN"));
        }
        if (places < 1) {
            return Mono.error(ProblemException.badRequest("Le nombre de places doit être positif."));
        }
        int minute = debut.getHour() * 60 + debut.getMinute();
        return depot.plages(entrepriseId)
                .filter(p -> p.jour() == debut.getDayOfWeek() && debut.getSecond() == 0 && debut.getNano() == 0
                        && p.accepte(minute, duree(dureeMinutes, p)))
                .next()
                .switchIfEmpty(Mono.error(refus("Ce créneau n'est pas proposé.", "CRENEAU_HORS_HORAIRES")))
                .flatMap(plage -> {
                    ZonedDateTime fin = debut.plusMinutes(duree(dureeMinutes, plage));
                    Reservation reservation = new Reservation(UUID.randomUUID(), tenantId, entrepriseId, offreId,
                            debut.toInstant(), fin.toInstant(), places);
                    return depot.reserver(reservation, plage.places()).flatMap(prise -> prise
                            ? Mono.just(new Prise(reservation.id(), debut.toOffsetDateTime(), fin.toOffsetDateTime()))
                            : Mono.error(ProblemException.conflict("Il ne reste plus assez de places sur ce créneau.")
                                    .violatedRule("CRENEAU_COMPLET").requiredAction("CHOISIR_AUTRE_CRENEAU")));
                });
    }

    public Mono<Boolean> annuler(UUID entrepriseId, UUID reservationId) {
        return depot.annuler(entrepriseId, reservationId);
    }

    private static int duree(Integer demandee, PlageOuverture plage) {
        return demandee == null || demandee <= 0 ? plage.pasMinutes() : Math.min(demandee, DUREE_MAX_MINUTES);
    }

    private static ProblemException refus(String message, String regle) {
        return ProblemException.unprocessable(message).violatedRule(regle).requiredAction("CHOISIR_AUTRE_CRENEAU");
    }
}
