package com.yowyob.businesscore.adapter.out.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.function.Supplier;

/**
 * Redis accélère la plateforme mais ne doit jamais l'arrêter : chaque usage a une solution de repli. Après un
 * échec, Redis est laissé de côté 30 secondes, pour ne pas faire attendre sa connexion à chaque requête.
 */
@Component
public class EtatRedis {

    private static final Logger log = LoggerFactory.getLogger(EtatRedis.class);
    private static final long PAUSE_MS = 30_000;

    private volatile long reessayeA;

    public <T> Mono<T> ou(Supplier<Mono<T>> avecRedis, Supplier<Mono<T>> sansRedis) {
        return Mono.defer(() -> enPause() ? sansRedis.get() : avecRedis.get().onErrorResume(e -> {
            signaler(e);
            return sansRedis.get();
        }));
    }

    /** Pour un traitement de fond, qui attendra le passage suivant. */
    public <T> Flux<T> siPresent(Supplier<Flux<T>> avecRedis) {
        return Flux.defer(() -> enPause() ? Flux.empty() : avecRedis.get().onErrorResume(e -> {
            signaler(e);
            return Flux.empty();
        }));
    }

    private boolean enPause() {
        return System.currentTimeMillis() < reessayeA;
    }

    private void signaler(Throwable e) {
        reessayeA = System.currentTimeMillis() + PAUSE_MS;
        log.warn("Redis ne répond pas ({}) : la base et la mémoire prennent le relais", e.getMessage());
    }
}
