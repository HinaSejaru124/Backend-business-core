package com.yowyob.businesscore.domain.platform;

import com.yowyob.businesscore.domain.shared.Declencheur;
import com.yowyob.businesscore.domain.shared.TypeEtape;

import java.util.List;

/**
 * Les trois actes qu'un client peut déclencher depuis la plateforme, et leurs étapes.
 *
 * <p>Aucune ne contient d'étape kernel ({@code ENREGISTRER_VENTE}, {@code ENCAISSER}) : le kernel refuse
 * aujourd'hui ces actes sans l'utilisateur connecté. La commande vit donc sur la plateforme et l'interface
 * dit clairement que la vente n'est pas transmise.
 */
public enum OperationModele {

    COMMANDE("commande", Declencheur.AVANT_VENTE,
            List.of(TypeEtape.CALCULER_MONTANT, TypeEtape.EVALUER_REGLES, TypeEtape.EMETTRE_EVENEMENT)),
    RESERVATION("reservation", Declencheur.AVANT_RESERVATION,
            List.of(TypeEtape.CALCULER_MONTANT, TypeEtape.EVALUER_REGLES, TypeEtape.RESERVER_CRENEAU,
                    TypeEtape.EMETTRE_EVENEMENT)),
    DEVIS("devis", Declencheur.AVANT_OPERATION, List.of(TypeEtape.EMETTRE_EVENEMENT));

    private final String nom;
    private final Declencheur declencheur;
    private final List<TypeEtape> etapes;

    OperationModele(String nom, Declencheur declencheur, List<TypeEtape> etapes) {
        this.nom = nom;
        this.declencheur = declencheur;
        this.etapes = etapes;
    }

    public String nom() {
        return nom;
    }

    public Declencheur declencheur() {
        return declencheur;
    }

    public List<TypeEtape> etapes() {
        return etapes;
    }
}
