package com.yowyob.businesscore.adapter.in.rest.auth;

import com.yowyob.businesscore.application.context.BusinessContext;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

@Schema(description = "Profil de l'utilisateur authentifié (claims JWT kernel + identité développeur BC)")
public record MeResponse(
        @Schema(description = "Tenant kernel (`tid`)") UUID tenantId,
        @Schema(description = "Acteur kernel (`actor`)") UUID actorId,
        @Schema(description = "Permissions dérivées du JWT") List<String> permissions,
        @Schema(description = "Présence de `organizations:write`") boolean owner,
        @Schema(description = "Identifiant développeur BC stable — public, ne change jamais, "
                + "distinct des clés API (secrètes, scopées à une application)")
        UUID developerId,
        String email,
        @Schema(example = "FREE") String plan,
        @Schema(description = "Nom de l'entreprise du développeur (navbar) ; null tant qu'elle n'est pas "
                + "encore choisie — cf. GET /v1/enterprise/status", example = "Techfast Technologies")
        String entrepriseNom,
        @Schema(description = "Cette personne administre la plateforme (routes `/v1/admin`)") boolean admin
) {

    public static MeResponse depuis(BusinessContext ctx, UUID developerId, String email, String plan,
                                    String entrepriseNom, boolean admin) {
        return new MeResponse(
                ctx.tenantId(),
                ctx.actorId(),
                List.copyOf(ctx.roles()),
                ctx.hasRole("organizations:write"),
                developerId,
                email,
                plan,
                entrepriseNom,
                admin);
    }
}
