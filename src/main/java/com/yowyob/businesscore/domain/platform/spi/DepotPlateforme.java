package com.yowyob.businesscore.domain.platform.spi;

import com.yowyob.businesscore.domain.platform.Activation;
import com.yowyob.businesscore.domain.platform.ApplicationPublique;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Port de sortie — ce que la plateforme maîtresse a ouvert ou montre pour un tenant. La RLS isole le tenant. */
public interface DepotPlateforme {

    Mono<Activation> enregistrer(Activation activation);

    Mono<Activation> parOrganisation(UUID organizationId);

    Mono<Activation> parEntreprise(UUID entrepriseId);

    Mono<Void> supprimer(UUID entrepriseId);

    /** Applications du tenant créées par la plateforme : elles ne comptent pas dans le forfait du développeur. */
    Mono<Long> compter();

    /** Logiciels de l'organisation déclarés en production avec une adresse web, hors activités de la plateforme. */
    Flux<ApplicationPublique> applicationsPubliques(UUID organizationId);
}
