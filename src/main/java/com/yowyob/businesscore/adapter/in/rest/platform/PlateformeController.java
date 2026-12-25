package com.yowyob.businesscore.adapter.in.rest.platform;

import com.yowyob.businesscore.adapter.in.rest.operation.ExecuterOperationRequest;
import com.yowyob.businesscore.adapter.in.rest.operation.OperationResultResponse;
import com.yowyob.businesscore.adapter.in.rest.trace.OperationTraceResponse;
import com.yowyob.businesscore.application.context.BusinessContextHolder;
import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.application.usecase.platform.ActivationService;
import com.yowyob.businesscore.application.usecase.platform.PlateformeService;
import com.yowyob.businesscore.domain.agenda.Creneau;
import com.yowyob.businesscore.domain.shared.FormePrix;
import com.yowyob.businesscore.domain.platform.ApplicationPublique;
import com.yowyob.businesscore.domain.platform.ModeleMetier;
import com.yowyob.businesscore.domain.platform.OperationModele;
import com.yowyob.businesscore.domain.platform.RegleSimple;
import com.yowyob.businesscore.domain.shared.CycleVie;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Canal entre serveurs : Business Book fait tourner les activités que leurs propriétaires ont ouvertes.
 * Accès par clé de plateforme uniquement (cf. {@code PlateformeAuthenticationConverter}).
 */
@Tag(name = "Plateforme", description = "Canal réservé au serveur Business Book")
@RestController
@RequestMapping("/v1/platform")
public class PlateformeController {

    private final PlateformeService plateforme;
    private final ActivationService activations;

    public PlateformeController(PlateformeService plateforme, ActivationService activations) {
        this.plateforme = plateforme;
        this.activations = activations;
    }

    public record ModeleReponse(String code, String nom, String description, List<String> operations) {
    }

    public record ArticleRequete(
            @Schema(description = "Identifiant du service côté plateforme") @NotNull UUID id,
            @NotBlank @Size(max = 255) String nom,
            @Schema(example = "FIXE") @NotNull FormePrix formePrix,
            @Schema(description = "Prix, seulement pour FIXE", example = "1500") BigDecimal prix
    ) {
    }

    public record CatalogueRequete(@NotNull @Size(max = 500) List<@Valid @NotNull ArticleRequete> articles) {
    }

    public record AgendaRequete(@NotNull @Size(max = 50) List<ActiviteReponse.@NotNull Plage> plages) {
    }

    public record RegleRequete(
            @NotNull RegleSimple.Type type,
            @Schema(example = "commande") @NotBlank String operation,
            @Schema(example = "2000") BigDecimal seuil,
            @Schema(description = "Remise en pourcentage, pour les règles de remise", example = "10") BigDecimal remise
    ) {
    }

    public record CycleVieRequete(@NotNull CycleVie cycleVie) {
    }

    @Operation(summary = "Modèles d'activité proposés aux commerçants")
    @GetMapping("/templates")
    public Flux<ModeleReponse> modeles() {
        return Flux.fromArray(ModeleMetier.values()).map(m -> new ModeleReponse(m.name(), m.nom(), m.description(),
                m.operations().stream().map(OperationModele::nom).toList()));
    }

    @Operation(summary = "Consulter une activité", description = "Opérations, règles, horaires et état.")
    @GetMapping("/businesses/{businessId}")
    public Mono<ActiviteReponse> trouver(@PathVariable UUID businessId) {
        return BusinessContextHolder.currentContext()
                .flatMap(ctx -> plateforme.fiche(businessId, ctx)).map(ActiviteReponse::de);
    }

    @Operation(summary = "Mettre en pause ou reprendre", description = "Aucun effet sur l'organisation du kernel.")
    @PutMapping("/businesses/{businessId}/lifecycle")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> changerCycleVie(@PathVariable UUID businessId, @Valid @RequestBody CycleVieRequete requete) {
        return activations.changerCycleVie(businessId, requete.cycleVie()).then();
    }

    @Operation(summary = "Fermer une activité", description = "L'historique est conservé.")
    @DeleteMapping("/businesses/{businessId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> desactiver(@PathVariable UUID businessId) {
        return activations.desactiver(businessId);
    }

    @Operation(summary = "Envoyer des articles du catalogue",
            description = "Ajoute ou met à jour les articles donnés, tous ou aucun. Les autres ne changent pas.")
    @PutMapping("/businesses/{businessId}/offers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> envoyerCatalogue(@PathVariable UUID businessId, @Valid @RequestBody CatalogueRequete requete) {
        return plateforme.envoyerCatalogue(businessId, requete.articles().stream()
                .map(a -> new PlateformeService.Article(a.id(), a.nom(), a.formePrix(), a.prix())).toList());
    }

    @Operation(summary = "Retirer un article du catalogue")
    @DeleteMapping("/businesses/{businessId}/offers/{offerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> retirerArticle(@PathVariable UUID businessId, @PathVariable UUID offerId) {
        return plateforme.retirerArticle(businessId, offerId);
    }

    @Operation(summary = "Remplacer les horaires de réservation")
    @PutMapping("/businesses/{businessId}/schedule")
    public Mono<List<ActiviteReponse.Plage>> definirAgenda(@PathVariable UUID businessId,
                                                           @Valid @RequestBody AgendaRequete requete) {
        return BusinessContextHolder.currentContext()
                .flatMap(ctx -> plateforme.definirAgenda(businessId,
                        requete.plages().stream().map(ActiviteReponse.Plage::versDomaine).toList(), ctx))
                .map(plages -> plages.stream().map(ActiviteReponse.Plage::de).toList());
    }

    @Operation(summary = "Créneaux d'un jour",
            description = "`duree` : durée de la prestation en minutes, sinon celle d'un créneau. "
                    + "Un créneau complet est renvoyé avec 0 place libre.")
    @GetMapping("/businesses/{businessId}/slots")
    public Mono<List<Creneau>> creneaux(@PathVariable UUID businessId,
                                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                        @RequestParam(required = false) Integer duree) {
        return plateforme.creneaux(businessId, date, duree);
    }

    @Operation(summary = "Ajouter une règle")
    @PostMapping("/businesses/{businessId}/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<ActiviteReponse.Regle> ajouterRegle(@PathVariable UUID businessId,
                                                    @Valid @RequestBody RegleRequete requete) {
        OperationModele operation = Arrays.stream(OperationModele.values())
                .filter(o -> o.nom().equalsIgnoreCase(requete.operation().trim())).findFirst().orElse(null);
        return BusinessContextHolder.currentContext()
                .flatMap(ctx -> plateforme.ajouterRegle(businessId,
                        RegleSimple.saisir(requete.type(), operation, requete.seuil(), requete.remise()), ctx))
                .map(ActiviteReponse.Regle::de);
    }

    @Operation(summary = "Supprimer une règle")
    @DeleteMapping("/businesses/{businessId}/rules/{ruleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> supprimerRegle(@PathVariable UUID businessId, @PathVariable UUID ruleId) {
        return plateforme.supprimerRegle(businessId, ruleId);
    }

    @Operation(summary = "Exécuter une commande, une réservation ou un devis",
            description = """
                    La clé d'idempotence est obligatoire : répéter l'appel rend le même résultat sans refaire l'acte.
                    Paramètres : `offreId`, `quantite`, `prixAttendu`, `creneau`, `dureeMinutes`.
                    """)
    @PostMapping("/businesses/{businessId}/operations/{name}:execute")
    public Mono<OperationResultResponse> executer(@PathVariable UUID businessId, @PathVariable String name,
                                                  @RequestHeader(value = "Idempotency-Key", required = false) String cle,
                                                  @RequestBody ExecuterOperationRequest requete) {
        if (cle == null || cle.isBlank()) {
            return Mono.error(ProblemException.badRequest("L'en-tête Idempotency-Key est obligatoire."));
        }
        return BusinessContextHolder.currentContext()
                .flatMap(ctx -> plateforme.executer(businessId, name, cle, requete.parametresOuVide(), ctx))
                .map(r -> new OperationResultResponse(r.statut().name(),
                        r.transactionKernelId() == null ? null : r.transactionKernelId().toString(),
                        r.traceId(), r.details()));
    }

    @Operation(summary = "Annuler une réservation", description = "Le créneau redevient libre.")
    @PostMapping("/businesses/{businessId}/bookings/{bookingId}:cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> annulerReservation(@PathVariable UUID businessId, @PathVariable UUID bookingId) {
        return plateforme.annulerReservation(businessId, bookingId);
    }

    @Operation(summary = "Dernières opérations exécutées")
    @GetMapping("/businesses/{businessId}/traces")
    public Flux<OperationTraceResponse> traces(@PathVariable UUID businessId,
                                               @RequestParam(defaultValue = "50") int limite) {
        return plateforme.traces(businessId, limite).map(OperationTraceResponse::depuis);
    }

    @Operation(summary = "Applications publiques d'une organisation",
            description = "Logiciels en production, avec une adresse web, construits avec Business Core.")
    @GetMapping("/organizations/{organizationId}/applications")
    public Flux<ApplicationPublique> applications(@PathVariable UUID organizationId) {
        return plateforme.applicationsPubliques(organizationId);
    }
}
