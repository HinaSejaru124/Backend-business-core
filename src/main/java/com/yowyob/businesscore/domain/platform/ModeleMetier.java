package com.yowyob.businesscore.domain.platform;

import com.yowyob.businesscore.domain.agenda.PlageOuverture;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import static com.yowyob.businesscore.domain.platform.OperationModele.COMMANDE;
import static com.yowyob.businesscore.domain.platform.OperationModele.DEVIS;
import static com.yowyob.businesscore.domain.platform.OperationModele.RESERVATION;

/**
 * Modèles d'activité proposés à un commerçant qui active son entreprise.
 *
 * <p>Un modèle est copié dans l'espace du commerçant : il obtient son propre Type Métier, qu'il peut faire
 * évoluer ensuite dans la console sans effet sur les autres. La première opération du modèle est celle
 * proposée par défaut pour ses offres.
 */
public enum ModeleMetier {

    BOUTIQUE("Boutique", "Articles à prix affiché, commandés en ligne et retirés ou payés sur place.",
            List.of(COMMANDE, DEVIS), null),
    PHARMACIE("Pharmacie", "Commande de produits à retirer, et rendez-vous pour les soins au comptoir.",
            List.of(COMMANDE, RESERVATION), new Semaine(8, 20, 30, 1)),
    RESTAURANT("Restaurant", "Plats à commander et tables à réserver.",
            List.of(COMMANDE, RESERVATION), new Semaine(11, 22, 60, 20)),
    BEAUTE("Salon de beauté", "Rendez-vous par prestation, et produits à commander.",
            List.of(RESERVATION, COMMANDE), new Semaine(9, 19, 30, 2)),
    SANTE("Cabinet de santé", "Rendez-vous de consultation et demandes de devis.",
            List.of(RESERVATION, DEVIS), new Semaine(8, 17, 30, 1)),
    ARTISAN("Artisanat et services", "Devis sur mesure et rendez-vous sur place.",
            List.of(DEVIS, RESERVATION), new Semaine(8, 17, 60, 1)),
    AUTRE("Autre activité", "Commandes, réservations et devis.",
            List.of(COMMANDE, RESERVATION, DEVIS), new Semaine(8, 18, 60, 1));

    private final String nom;
    private final String description;
    private final List<OperationModele> operations;
    private final Semaine semaine;

    ModeleMetier(String nom, String description, List<OperationModele> operations, Semaine semaine) {
        this.nom = nom;
        this.description = description;
        this.operations = operations;
        this.semaine = semaine;
    }

    public String nom() {
        return nom;
    }

    public String description() {
        return description;
    }

    public List<OperationModele> operations() {
        return operations;
    }

    /** Horaires de départ, du lundi au samedi, que le commerçant ajuste ensuite. */
    public List<PlageOuverture> agendaDeDepart() {
        return semaine == null ? List.of() : semaine.plages();
    }

    public static ModeleMetier depuisCode(String code) {
        return Arrays.stream(values()).filter(m -> m.name().equalsIgnoreCase(code == null ? "" : code.trim()))
                .findFirst().orElse(null);
    }

    private record Semaine(int ouverture, int fermeture, int pasMinutes, int places) {
        List<PlageOuverture> plages() {
            return EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.SATURDAY).stream()
                    .map(jour -> new PlageOuverture(jour, LocalTime.of(ouverture, 0), LocalTime.of(fermeture, 0), pasMinutes, places))
                    .toList();
        }
    }
}
