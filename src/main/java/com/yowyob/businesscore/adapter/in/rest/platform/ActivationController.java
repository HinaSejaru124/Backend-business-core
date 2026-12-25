package com.yowyob.businesscore.adapter.in.rest.platform;

import com.yowyob.businesscore.application.context.BusinessContextHolder;
import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.application.usecase.platform.ActivationService;
import com.yowyob.businesscore.domain.platform.ModeleMetier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Seule route de la plateforme qui exige la session du commerçant : ouvrir une activité engage son
 * organisation, le kernel doit confirmer qu'elle est bien à lui.
 */
@Tag(name = "Plateforme")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/v1/activations")
public class ActivationController {

    private final ActivationService activations;

    public ActivationController(ActivationService activations) {
        this.activations = activations;
    }

    @Schema(description = "Ouverture de l'activité d'une organisation")
    public record Demande(
            @Schema(description = "Organisation kernel du commerçant") @NotNull UUID organizationId,
            @Schema(example = "Boulangerie Akwa") @NotBlank @Size(max = 255) String nom,
            @Schema(example = "BOUTIQUE") @NotBlank String modele
    ) {
    }

    @Operation(summary = "Ouvrir une activité",
            description = """
                    Copie un modèle d'activité dans l'espace du commerçant : type métier publié, opérations,
                    application, horaires de départ. Répéter l'appel renvoie l'activité existante (`200`).
                    """)
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Activité ouverte"),
            @ApiResponse(responseCode = "200", description = "Activité déjà ouverte"),
            @ApiResponse(responseCode = "403", description = "Organisation d'un autre compte"),
            @ApiResponse(responseCode = "502", description = "Kernel injoignable, rien n'a été créé")
    })
    @PostMapping
    public Mono<ResponseEntity<ActiviteReponse>> activer(@Valid @RequestBody Demande demande) {
        ModeleMetier modele = ModeleMetier.depuisCode(demande.modele());
        if (modele == null) {
            return Mono.error(ProblemException.badRequest("Modèle d'activité inconnu : " + demande.modele()));
        }
        return BusinessContextHolder.currentContext()
                .flatMap(ctx -> activations.activer(demande.organizationId(), demande.nom().trim(), modele, ctx))
                .map(r -> ResponseEntity.status(r.nouvelle() ? HttpStatus.CREATED : HttpStatus.OK)
                        .body(ActiviteReponse.de(r)));
    }
}
