package com.yowyob.businesscore.domain.agenda;

import com.yowyob.businesscore.application.error.ProblemException;

import java.time.DayOfWeek;
import java.time.LocalTime;

/**
 * Plage hebdomadaire pendant laquelle une application accepte des réservations, découpée en créneaux de
 * {@code pasMinutes}. {@code places} est le nombre de réservations servies en même temps.
 * Une fin à 00:00 signifie minuit, la fin de la journée.
 */
public record PlageOuverture(DayOfWeek jour, LocalTime debut, LocalTime fin, int pasMinutes, int places) {

    private static final int MINUTES_PAR_JOUR = 24 * 60;

    public PlageOuverture {
        if (jour == null || debut == null || fin == null) {
            throw ProblemException.badRequest("Une plage exige un jour, une heure de début et une heure de fin.");
        }
        if (pasMinutes < 5 || pasMinutes > 12 * 60) {
            throw ProblemException.badRequest("La durée d'un créneau doit être comprise entre 5 minutes et 12 heures.");
        }
        if (places < 1 || places > 1000) {
            throw ProblemException.badRequest("Le nombre de places doit être compris entre 1 et 1000.");
        }
        if (minutes(debut) + pasMinutes > minutesFin(fin)) {
            throw ProblemException.badRequest("La plage de " + debut + " à " + fin + " ne contient aucun créneau entier.");
        }
    }

    public int minuteDebut() {
        return minutes(debut);
    }

    public int minuteFin() {
        return minutesFin(fin);
    }

    /** Un rendez-vous de {@code duree} minutes peut-il commencer à cette minute de la journée ? */
    public boolean accepte(int minute, int duree) {
        return minute >= minuteDebut() && (minute - minuteDebut()) % pasMinutes == 0 && minute + duree <= minuteFin();
    }

    public boolean chevauche(PlageOuverture autre) {
        return jour == autre.jour && minuteDebut() < autre.minuteFin() && autre.minuteDebut() < minuteFin();
    }

    private static int minutes(LocalTime heure) {
        return heure.getHour() * 60 + heure.getMinute();
    }

    private static int minutesFin(LocalTime heure) {
        return heure.equals(LocalTime.MIDNIGHT) ? MINUTES_PAR_JOUR : minutes(heure);
    }
}
