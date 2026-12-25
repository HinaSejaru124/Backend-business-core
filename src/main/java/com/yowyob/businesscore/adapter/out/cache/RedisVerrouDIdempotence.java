package com.yowyob.businesscore.adapter.out.cache;

import com.yowyob.businesscore.domain.port.out.VerrouDIdempotence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Implémentation socle du verrou d'idempotence sur Redis.
 * {@code SET key value NX EX ttl} : la première exécution acquiert le verrou, les rejeux échouent.
 *
 * <p>Si Redis ne répond pas, le verrou est tenu en mémoire : la protection reste entière sur une seule
 * instance. Entre plusieurs instances, la clé unique de la trace en base empêche encore le double
 * enregistrement. Redis est réessayé toutes les 30 secondes, pour ne pas ralentir chaque opération.
 */
@Component
public class RedisVerrouDIdempotence implements VerrouDIdempotence {

    private static final Logger log = LoggerFactory.getLogger(RedisVerrouDIdempotence.class);
    private static final String PREFIX = "bc:idem:";
    private static final long PAUSE_SANS_REDIS_MS = 30_000;

    private final ReactiveStringRedisTemplate redis;
    private final Map<String, Long> memoire = new ConcurrentHashMap<>();
    private volatile long redisReessayeA;

    public RedisVerrouDIdempotence(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Boolean> acquerir(String cleIdempotence, Duration ttl) {
        String cle = PREFIX + cleIdempotence;
        if (System.currentTimeMillis() < redisReessayeA) {
            return Mono.fromSupplier(() -> acquerirEnMemoire(cle, ttl));
        }
        return redis.opsForValue().setIfAbsent(cle, "1", ttl)
                .onErrorResume(e -> {
                    signaler(e);
                    return Mono.fromSupplier(() -> acquerirEnMemoire(cle, ttl));
                });
    }

    @Override
    public Mono<Void> liberer(String cleIdempotence) {
        String cle = PREFIX + cleIdempotence;
        return Mono.defer(() -> memoire.remove(cle) != null
                ? Mono.empty()
                : redis.delete(cle).then());
    }

    private boolean acquerirEnMemoire(String cle, Duration ttl) {
        long maintenant = System.currentTimeMillis();
        memoire.values().removeIf(expiration -> expiration <= maintenant);
        return memoire.putIfAbsent(cle, maintenant + ttl.toMillis()) == null;
    }

    private void signaler(Throwable e) {
        redisReessayeA = System.currentTimeMillis() + PAUSE_SANS_REDIS_MS;
        log.warn("Redis ne répond pas ({}) : le verrou d'idempotence est tenu en mémoire", e.getMessage());
    }
}
