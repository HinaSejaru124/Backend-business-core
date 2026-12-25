package com.yowyob.businesscore.application.saga.etape;

import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.application.saga.ClesContexte;
import com.yowyob.businesscore.application.saga.Valeurs;
import com.yowyob.businesscore.domain.offer.DefinitionOffre;
import com.yowyob.businesscore.domain.offer.spi.DepotOffre;
import com.yowyob.businesscore.domain.port.internal.ContexteEtape;
import com.yowyob.businesscore.domain.port.internal.ExecuteurDEtape;
import com.yowyob.businesscore.domain.shared.FormePrix;
import com.yowyob.businesscore.domain.shared.TypeEtape;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Étape {@code CALCULER_MONTANT} — pose le montant à partir du prix enregistré de l'offre. Un montant
 * envoyé par l'appelant est toujours ignoré : personne ne choisit son prix.
 *
 * <p>L'appelant peut joindre {@code prixAttendu}, le prix unitaire que le client a vu : s'il ne correspond plus,
 * l'opération est refusée au lieu de facturer un autre prix.
 *
 * <p>Offre « sur devis » : pas de montant pour un rendez-vous (il sera convenu sur place), refus pour une
 * commande. Une réservation sans offre (une table) n'a pas de montant non plus.
 */
@Component
public class CalculerMontantExecuteur implements ExecuteurDEtape {

    private static final int QUANTITE_MAX = 10_000;
    private static final String DEVISE = "XAF";

    private final DepotOffre depotOffre;

    public CalculerMontantExecuteur(DepotOffre depotOffre) {
        this.depotOffre = depotOffre;
    }

    @Override
    public TypeEtape typeSupporte() {
        return TypeEtape.CALCULER_MONTANT;
    }

    @Override
    public Mono<ContexteEtape> executer(ContexteEtape contexte) {
        ContexteEtape propre = contexte.sans(ClesContexte.MONTANT).sans(ClesContexte.PRIX_UNITAIRE);
        int quantite = Valeurs.versEntierOuDefaut(contexte.get(ClesContexte.QUANTITE), 1);
        if (quantite < 1 || quantite > QUANTITE_MAX) {
            return Mono.error(ProblemException.badRequest("La quantité doit être comprise entre 1 et " + QUANTITE_MAX + "."));
        }
        ContexteEtape avecQuantite = propre.avec(ClesContexte.QUANTITE, quantite);
        boolean rendezVous = contexte.get(ClesContexte.CRENEAU) != null;

        UUID offreId = Valeurs.versUuid(contexte.get(ClesContexte.OFFRE_ID));
        if (offreId == null) {
            return rendezVous ? Mono.just(avecQuantite)
                    : Mono.error(ProblemException.badRequest("offreId est requis pour l'étape CALCULER_MONTANT."));
        }
        UUID versionTypeId = Valeurs.versUuid(contexte.get(ClesContexte.VERSION_TYPE_ID));
        return depotOffre.parId(offreId)
                .filter(offre -> offre.versionTypeId().equals(versionTypeId))
                .switchIfEmpty(Mono.error(ProblemException.notFound("Offre introuvable pour cette application : " + offreId)))
                .flatMap(offre -> chiffrer(avecQuantite, offre, quantite, rendezVous));
    }

    private static Mono<ContexteEtape> chiffrer(ContexteEtape contexte, DefinitionOffre offre, int quantite,
                                                boolean rendezVous) {
        if (offre.formePrix() == FormePrix.SUR_DEVIS) {
            return rendezVous ? Mono.just(contexte)
                    : Mono.error(ProblemException.unprocessable("Cette offre est sur devis : elle ne se commande pas directement.")
                            .violatedRule("OFFRE_SUR_DEVIS").requiredAction("DEMANDER_DEVIS"));
        }
        BigDecimal prix = offre.formePrix() == FormePrix.GRATUIT ? BigDecimal.ZERO : offre.prix();
        BigDecimal attendu = Valeurs.versDecimal(contexte.get(ClesContexte.PRIX_ATTENDU));
        if (attendu != null && attendu.compareTo(prix) != 0) {
            return Mono.error(ProblemException.conflict("Le prix de cette offre a changé : il est maintenant de "
                            + prix.stripTrailingZeros().toPlainString() + " " + DEVISE + ".")
                    .violatedRule("PRIX_MODIFIE").requiredAction("CONFIRMER_NOUVEAU_PRIX"));
        }
        return Mono.just(contexte
                .avec(ClesContexte.PRIX_UNITAIRE, prix)
                .avec(ClesContexte.MONTANT, prix.multiply(BigDecimal.valueOf(quantite)))
                .avec(ClesContexte.DEVISE, DEVISE));
    }
}
