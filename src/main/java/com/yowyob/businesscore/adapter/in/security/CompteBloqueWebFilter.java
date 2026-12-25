package com.yowyob.businesscore.adapter.in.security;

import com.yowyob.businesscore.adapter.in.rest.error.ProblemResponseWriter;
import com.yowyob.businesscore.adapter.out.persistence.developer.DeveloperAccountRepository;
import com.yowyob.businesscore.application.context.BusinessContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Refuse la console à un développeur bloqué par l'administration.
 *
 * <p>Le blocage n'était lu qu'à {@code POST /v1/auth/login}. Une personne connectée par Business Book ne passe
 * pas par là, et un jeton déjà émis restait bon jusqu'à son expiration : le contrôle se fait donc à chaque
 * requête. {@code /v1/activations} n'est pas concerné : ouvrir la vente en ligne d'un commerce n'est pas un usage
 * de développeur, et Business Book a sa propre suspension.
 */
public class CompteBloqueWebFilter implements WebFilter {

    private final DeveloperAccountRepository comptes;
    private final ProblemResponseWriter writer;

    public CompteBloqueWebFilter(DeveloperAccountRepository comptes, ProblemResponseWriter writer) {
        this.comptes = comptes;
        this.writer = writer;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (exchange.getRequest().getPath().value().startsWith("/v1/activations")) {
            return chain.filter(exchange);
        }
        // Une seule décision, un seul abonnement à la suite : cf. BusinessContextWebFilter.
        return ReactiveSecurityContextHolder.getContext()
                .map(securityContext -> securityContext.getAuthentication())
                .ofType(JwtAuthenticationToken.class)
                .flatMap(jeton -> comptes.findByKernelTenantId(((BusinessContext) jeton.getPrincipal()).tenantId()))
                .map(compte -> "SUSPENDED".equalsIgnoreCase(compte.getStatus()))
                .defaultIfEmpty(false)
                .flatMap(bloque -> bloque
                        ? writer.write(exchange, HttpStatus.FORBIDDEN, "Compte bloqué",
                                "Votre compte développeur a été bloqué par l'administration. Contactez le support pour toute réclamation.")
                        : chain.filter(exchange));
    }
}
