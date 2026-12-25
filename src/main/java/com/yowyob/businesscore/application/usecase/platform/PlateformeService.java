package com.yowyob.businesscore.application.usecase.platform;

import com.yowyob.businesscore.application.context.BusinessContext;
import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.application.usecase.agenda.AgendaService;
import com.yowyob.businesscore.application.usecase.operation.ConsulterOperationService;
import com.yowyob.businesscore.application.usecase.operation.ExecuterOperationService;
import com.yowyob.businesscore.application.usecase.rule.GestionRegleService;
import com.yowyob.businesscore.domain.agenda.Creneau;
import com.yowyob.businesscore.domain.agenda.PlageOuverture;
import com.yowyob.businesscore.domain.enterprise.Entreprise;
import com.yowyob.businesscore.domain.offer.DefinitionOffre;
import com.yowyob.businesscore.domain.shared.FormePrix;
import com.yowyob.businesscore.domain.offer.spi.DepotOffre;
import com.yowyob.businesscore.domain.operation.ResultatExecution;
import com.yowyob.businesscore.domain.platform.Activation;
import com.yowyob.businesscore.domain.platform.ApplicationPublique;
import com.yowyob.businesscore.domain.platform.OperationModele;
import com.yowyob.businesscore.domain.platform.RegleSimple;
import com.yowyob.businesscore.domain.platform.spi.DepotPlateforme;
import com.yowyob.businesscore.domain.transaction.TraceOperation;
import com.yowyob.businesscore.domain.transaction.spi.PersisterTrace;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Use case — tout ce que la plateforme maîtresse fait sur une activité qu'elle a ouverte : envoyer le
 * catalogue, régler l'agenda et les règles, exécuter une commande, une réservation ou un devis.
 *
 * <p>Chaque méthode passe d'abord par {@link ActivationService#trouver} : une application créée autrement
 * (dans la console, par une intégration) reste hors de portée de la plateforme.
 */
@Service
public class PlateformeService {

    private static final int REGLES_MAX = 50;

    private final ActivationService activations;
    private final DepotPlateforme depotPlateforme;
    private final DepotOffre depotOffre;
    private final GestionRegleService regles;
    private final AgendaService agenda;
    private final ConsulterOperationService operations;
    private final ExecuterOperationService execution;
    private final PersisterTrace traces;
    private final TransactionalOperator transaction;

    public PlateformeService(ActivationService activations, DepotPlateforme depotPlateforme, DepotOffre depotOffre,
                             GestionRegleService regles, AgendaService agenda, ConsulterOperationService operations,
                             ExecuterOperationService execution, PersisterTrace traces,
                             ReactiveTransactionManager transactionManager) {
        this.activations = activations;
        this.depotPlateforme = depotPlateforme;
        this.depotOffre = depotOffre;
        this.regles = regles;
        this.agenda = agenda;
        this.operations = operations;
        this.execution = execution;
        this.traces = traces;
        this.transaction = TransactionalOperator.create(transactionManager);
    }

    /** Article du catalogue de la plateforme. {@code id} est l'identifiant du service côté plateforme. */
    public record Article(UUID id, String nom, FormePrix formePrix, BigDecimal prix) {
    }

    public record Fiche(Activation activation, Entreprise entreprise, List<String> operations,
                        List<RegleSimple> regles, List<PlageOuverture> agenda) {
    }

    public Mono<Fiche> fiche(UUID entrepriseId, BusinessContext ctx) {
        return activations.trouver(entrepriseId).flatMap(r -> Mono.zip(
                        operations.listerParEntreprise(entrepriseId, ctx).map(o -> o.definition().nom())
                                .collectSortedList(ordreDuModele(r.activation())),
                        regles.listerParEntreprise(entrepriseId).map(RegleSimple::depuis).collectList(),
                        agenda.plages(entrepriseId).collectList())
                .map(t -> new Fiche(r.activation(), r.entreprise(), t.getT1(), t.getT2(), t.getT3())));
    }

    /**
     * Ajoute ou met à jour des articles, tous ou aucun. Un article déjà identique n'est pas réécrit. Après une
     * réactivation, les offres de l'ancienne application passent à la nouvelle avec le même identifiant.
     */
    public Mono<Void> envoyerCatalogue(UUID entrepriseId, List<Article> articles) {
        return activations.trouver(entrepriseId).flatMap(r -> transaction.transactional(
                Flux.fromIterable(articles).concatMap(a -> enregistrer(r.entreprise().versionTypeId(), a)).then()));
    }

    private Mono<Void> enregistrer(UUID versionTypeId, Article article) {
        return Mono.fromCallable(() -> DefinitionOffre.nouvelle(article.id(), versionTypeId, article.nom(),
                        article.formePrix(), article.prix()))
                .flatMap(voulue -> depotOffre.parId(voulue.id())
                        .map(Optional::of).defaultIfEmpty(Optional.empty())
                        .flatMap(trouvee -> {
                            DefinitionOffre existante = trouvee.orElse(null);
                            if (existante == null) {
                                return depotOffre.enregistrer(voulue).then();
                            }
                            return identiques(existante, voulue) ? Mono.<Void>empty()
                                    : depotOffre.enregistrer(voulue.avecCapacites(existante.capacites())).then();
                        }));
    }

    /** Retire un article. Déjà absent : rien à signaler. */
    public Mono<Void> retirerArticle(UUID entrepriseId, UUID offreId) {
        return activations.trouver(entrepriseId)
                .flatMap(r -> depotOffre.parId(offreId)
                        .filter(o -> o.versionTypeId().equals(r.entreprise().versionTypeId()))
                        .flatMap(o -> depotOffre.supprimer(o.id())));
    }

    public Mono<List<PlageOuverture>> definirAgenda(UUID entrepriseId, List<PlageOuverture> plages, BusinessContext ctx) {
        return activations.trouver(entrepriseId)
                .flatMap(r -> agenda.definirPlages(ctx.tenantId(), entrepriseId, plages));
    }

    public Mono<List<Creneau>> creneaux(UUID entrepriseId, LocalDate jour, Integer dureeMinutes) {
        return activations.trouver(entrepriseId).flatMap(r -> agenda.creneaux(entrepriseId, jour, dureeMinutes));
    }

    public Mono<RegleSimple> ajouterRegle(UUID entrepriseId, RegleSimple regle, BusinessContext ctx) {
        return activations.trouver(entrepriseId)
                .then(regles.listerParEntreprise(entrepriseId).count())
                .flatMap(n -> n >= REGLES_MAX
                        ? Mono.error(ProblemException.unprocessable("Une activité porte au plus " + REGLES_MAX + " règles."))
                        : regles.creerRegleLocale(entrepriseId, regle.operation().declencheur(), regle.condition(),
                                regle.type().effet(), List.of(), ctx))
                .map(RegleSimple::depuis);
    }

    public Mono<Void> supprimerRegle(UUID entrepriseId, UUID regleId) {
        return activations.trouver(entrepriseId).then(regles.supprimerLocale(entrepriseId, regleId));
    }

    /**
     * Le créneau pris et la trace sont écrits dans une seule transaction : jamais de place occupée par une
     * réservation que personne n'a obtenue. Deux envois simultanés de la même clé : le second relit la trace.
     */
    public Mono<ResultatExecution> executer(UUID entrepriseId, String operation, String cle,
                                            Map<String, Object> parametres, BusinessContext ctx) {
        return activations.trouver(entrepriseId)
                .then(Mono.defer(() -> transaction.transactional(
                        execution.executer(entrepriseId, operation, cle, parametres, ctx))))
                .onErrorResume(DataIntegrityViolationException.class, e -> traces.trouverParCleIdempotence(cle)
                        .flatMap(trace -> execution.executer(entrepriseId, operation, cle, parametres, ctx))
                        .switchIfEmpty(Mono.error(e)));
    }

    /** Rend le créneau. Annuler deux fois ne fait rien de plus. */
    public Mono<Void> annulerReservation(UUID entrepriseId, UUID reservationId) {
        return activations.trouver(entrepriseId).then(agenda.annuler(entrepriseId, reservationId)).then();
    }

    public Flux<TraceOperation> traces(UUID entrepriseId, int limite) {
        return activations.trouver(entrepriseId)
                .thenMany(Flux.defer(() -> traces.dernieres(entrepriseId, Math.clamp(limite, 1, 200))));
    }

    public Flux<ApplicationPublique> applicationsPubliques(UUID organizationId) {
        return depotPlateforme.applicationsPubliques(organizationId);
    }

    /** L'opération proposée par défaut d'abord, comme dans le modèle ; les ajouts de la console ensuite. */
    private static Comparator<String> ordreDuModele(Activation activation) {
        List<String> modele = activation.modele().operations().stream().map(OperationModele::nom).toList();
        return Comparator.<String>comparingInt(nom -> modele.contains(nom) ? modele.indexOf(nom) : modele.size())
                .thenComparing(Comparator.naturalOrder());
    }

    private static boolean identiques(DefinitionOffre a, DefinitionOffre b) {
        return a.versionTypeId().equals(b.versionTypeId()) && a.nom().equals(b.nom()) && a.formePrix() == b.formePrix()
                && (Objects.equals(a.prix(), b.prix())
                || a.prix() != null && b.prix() != null && a.prix().compareTo(b.prix()) == 0);
    }
}
