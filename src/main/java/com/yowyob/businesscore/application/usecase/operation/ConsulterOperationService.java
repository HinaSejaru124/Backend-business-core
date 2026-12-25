package com.yowyob.businesscore.application.usecase.operation;

import com.yowyob.businesscore.application.context.BusinessContext;
import com.yowyob.businesscore.application.error.ProblemException;
import com.yowyob.businesscore.domain.operation.DefinitionOperation;
import com.yowyob.businesscore.domain.operation.OperationAvecEtapes;
import com.yowyob.businesscore.domain.operation.spi.PersisterOperation;
import com.yowyob.businesscore.domain.operation.spi.ResoudreEntreprise;
import com.yowyob.businesscore.domain.port.out.PersisterVersionType;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Comparator;
import java.util.UUID;

/**
 * Use case — lister / consulter les opérations d'une version de Type, ou celles d'une entreprise
 * (résolues via sa version épinglée).
 */
@Service
public class ConsulterOperationService {

    private final ResoudreEntreprise resoudreEntreprise;
    private final PersisterOperation persisterOperation;
    private final PersisterVersionType persisterVersionType;

    public ConsulterOperationService(ResoudreEntreprise resoudreEntreprise,
                                     PersisterOperation persisterOperation,
                                     PersisterVersionType persisterVersionType) {
        this.persisterVersionType = persisterVersionType;
        this.resoudreEntreprise = resoudreEntreprise;
        this.persisterOperation = persisterOperation;
    }

    public Flux<OperationAvecEtapes> listerParVersion(UUID typeId, int numeroVersion, BusinessContext ctx) {
        return persisterVersionType.trouverParTypeEtNumero(typeId, numeroVersion)
                .switchIfEmpty(Mono.error(ProblemException.notFound(
                        "Version " + numeroVersion + " introuvable pour le type " + typeId)))
                .doOnNext(version -> version.verifierAppartenance(ctx.tenantId()))
                .flatMapMany(version -> avecEtapes(version.id()));
    }

    public Flux<OperationAvecEtapes> listerParEntreprise(UUID entrepriseId, BusinessContext ctx) {
        return resoudreEntreprise.resoudre(entrepriseId)
                .switchIfEmpty(Mono.error(ProblemException.notFound(
                        "Application introuvable : " + entrepriseId)))
                .flatMapMany(entreprise -> avecEtapes(entreprise.versionTypeId()));
    }

    /** Par nom, pour que la liste garde le même ordre d'un appel à l'autre. */
    private Flux<OperationAvecEtapes> avecEtapes(UUID versionTypeId) {
        return persisterOperation.listerParVersion(versionTypeId)
                .sort(Comparator.comparing(DefinitionOperation::nom))
                .concatMap(definition -> persisterOperation.listerEtapes(definition.id())
                        .collectList()
                        .map(etapes -> new OperationAvecEtapes(definition, etapes)));
    }

    public Mono<OperationAvecEtapes> trouverParNom(UUID entrepriseId, String nom, BusinessContext ctx) {
        return resoudreEntreprise.resoudre(entrepriseId)
                .switchIfEmpty(Mono.error(ProblemException.notFound(
                        "Application introuvable : " + entrepriseId)))
                .flatMap(entreprise -> persisterOperation
                        .trouverParVersionEtNom(entreprise.versionTypeId(), nom)
                        .switchIfEmpty(Mono.error(ProblemException.notFound(
                                "Opération introuvable : " + nom)))
                        .flatMap(definition -> persisterOperation.listerEtapes(definition.id())
                                .collectList()
                                .map(etapes -> new OperationAvecEtapes(definition, etapes))));
    }
}
