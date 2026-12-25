package com.yowyob.businesscore.adapter.in.security;

import com.yowyob.businesscore.application.context.BusinessContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.authentication.ServerAuthenticationConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Reconnaît la plateforme maîtresse à l'en-tête {@code X-BC-Platform-Key}, et lit dans
 * {@code X-BC-Tenant-Id} l'espace du commerçant pour lequel elle agit.
 *
 * <p>La plateforme vérifie elle-même qui a le droit de gérer l'entreprise avant d'appeler. Elle ne peut agir
 * ici que sur les activités ouvertes par {@code POST /v1/activations}, avec l'accord du propriétaire.
 *
 * <p>Sans clé configurée ({@code businesscore.platform.key} vide), le canal est fermé.
 */
@Component
public class PlateformeAuthenticationConverter implements ServerAuthenticationConverter {

    public static final String HEADER_CLE = "X-BC-Platform-Key";
    public static final String HEADER_TENANT = "X-BC-Tenant-Id";

    private final byte[] empreinteCle;

    public PlateformeAuthenticationConverter(@Value("${businesscore.platform.key:}") String cle) {
        this.empreinteCle = cle.isBlank() ? null : empreinte(cle.trim());
    }

    @Override
    public Mono<Authentication> convert(ServerWebExchange exchange) {
        HttpHeaders headers = exchange.getRequest().getHeaders();
        String cle = headers.getFirst(HEADER_CLE);
        if (cle == null || cle.isBlank()) {
            return Mono.empty();
        }
        // Comparaison d'empreintes à temps constant : le temps de réponse n'aide pas à deviner la clé.
        if (empreinteCle == null || !MessageDigest.isEqual(empreinteCle, empreinte(cle.trim()))) {
            return Mono.error(new BadCredentialsException("Clé de plateforme invalide"));
        }
        UUID tenantId;
        try {
            tenantId = UUID.fromString(String.valueOf(headers.getFirst(HEADER_TENANT)).trim());
        } catch (IllegalArgumentException e) {
            return Mono.error(new BadCredentialsException("En-tête " + HEADER_TENANT + " absent ou invalide"));
        }
        return Mono.just(new PlateformeAuthenticationToken(new BusinessContext(
                tenantId, null, Set.of(), null, UUID.randomUUID().toString(), Locale.FRENCH)));
    }

    private static byte[] empreinte(String valeur) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(valeur.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 est fourni par toute JVM", e);
        }
    }
}
