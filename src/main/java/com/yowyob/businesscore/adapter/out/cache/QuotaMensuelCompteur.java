package com.yowyob.businesscore.adapter.out.cache;

import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.YearMonth;
import java.util.UUID;

/**
 * Compteur mensuel de requêtes par développeur (Redis, O(1)) — source de l'enforcement des quotas.
 *
 * <p>Une valeur absolue par (développeur, mois), TTL ~40 j. En cas d'absence (éviction / démarrage /
 * nouveau mois), {@code QuotaService} la reconstruit depuis la base ({@code api_key_usage_daily} +
 * compteurs live du jour) puis {@link #initialiser} la pose ; elle est ensuite maintenue par
 * {@link #incrementer}. Sans Redis, le compteur est « absent » : le quota est relu en base à chaque fois. Le comptage ne doit jamais faire échouer une requête (best-effort).
 */
@Component
public class QuotaMensuelCompteur {

    private static final String PREFIX = "bc:quota:";
    private static final Duration TTL = Duration.ofDays(40);

    private final ReactiveStringRedisTemplate redis;
    private final EtatRedis etat;

    public QuotaMensuelCompteur(ReactiveStringRedisTemplate redis, EtatRedis etat) {
        this.redis = redis;
        this.etat = etat;
    }

    /** Valeur courante, ou {@link Mono#empty()} si le compteur n'existe pas encore. */
    public Mono<Long> lire(UUID developerId, YearMonth mois) {
        return etat.ou(() -> redis.opsForValue().get(cle(developerId, mois)).map(Long::parseLong), Mono::empty);
    }

    /** Pose la valeur de base seulement si le compteur est absent (idempotent, sans écraser). */
    public Mono<Boolean> initialiser(UUID developerId, YearMonth mois, long base) {
        return etat.ou(() -> redis.opsForValue().setIfAbsent(cle(developerId, mois), Long.toString(base), TTL),
                () -> Mono.just(Boolean.FALSE));
    }

    /** Incrémente d'une unité et prolonge le TTL (best-effort). */
    public Mono<Long> incrementer(UUID developerId, YearMonth mois) {
        String k = cle(developerId, mois);
        return etat.ou(() -> redis.opsForValue().increment(k)
                .flatMap(v -> redis.expire(k, TTL).thenReturn(v)), Mono::empty);
    }

    private static String cle(UUID developerId, YearMonth mois) {
        return PREFIX + developerId + ":" + mois; // YearMonth.toString() => "2026-07"
    }
}
