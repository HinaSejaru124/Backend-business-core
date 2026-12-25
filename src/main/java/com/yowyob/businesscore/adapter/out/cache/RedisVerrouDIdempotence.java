package com.yowyob.businesscore.adapter.out.cache;

import com.yowyob.businesscore.domain.port.out.VerrouDIdempotence;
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
 * enregistrement.
 */
@Component
public class RedisVerrouDIdempotence implements VerrouDIdempotence {

    private static final String PREFIX = "bc:idem:";

    private final ReactiveStringRedisTemplate redis;
    private final Map<String, Long> memoire = new ConcurrentHashMap<>();
    private final EtatRedis etat;

    public RedisVerrouDIdempotence(ReactiveStringRedisTemplate redis, EtatRedis etat) {
        this.redis = redis;
        this.etat = etat;
    }

    @Override
    public Mono<Boolean> acquerir(String cleIdempotence, Duration ttl) {
        String cle = PREFIX + cleIdempotence;
        return etat.ou(() -> redis.opsForValue().setIfAbsent(cle, "1", ttl),
                () -> Mono.fromSupplier(() -> acquerirEnMemoire(cle, ttl)));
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
}
