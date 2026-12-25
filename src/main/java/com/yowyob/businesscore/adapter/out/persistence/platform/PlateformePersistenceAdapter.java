package com.yowyob.businesscore.adapter.out.persistence.platform;

import com.yowyob.businesscore.domain.platform.Activation;
import com.yowyob.businesscore.domain.platform.ApplicationPublique;
import com.yowyob.businesscore.domain.platform.ModeleMetier;
import com.yowyob.businesscore.domain.platform.spi.DepotPlateforme;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.UUID;

/** Adapter R2DBC de la plateforme. La RLS isole le tenant. */
@Component
public class PlateformePersistenceAdapter implements DepotPlateforme {

    private static final String LIRE =
            "SELECT entreprise_id, tenant_id, organization_id, modele, activee_le FROM activation_plateforme ";

    private final DatabaseClient db;

    public PlateformePersistenceAdapter(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Activation> enregistrer(Activation a) {
        return db.sql("""
                        INSERT INTO activation_plateforme (entreprise_id, tenant_id, organization_id, modele, activee_le)
                        VALUES (:entreprise, :tenant, :organisation, :modele, :le)""")
                .bind("entreprise", a.entrepriseId()).bind("tenant", a.tenantId())
                .bind("organisation", a.organizationId()).bind("modele", a.modele().name()).bind("le", a.activeeLe())
                .then().thenReturn(a);
    }

    @Override
    public Mono<Activation> parOrganisation(UUID organizationId) {
        return lire("WHERE organization_id = :id", organizationId);
    }

    @Override
    public Mono<Activation> parEntreprise(UUID entrepriseId) {
        return lire("WHERE entreprise_id = :id", entrepriseId);
    }

    private Mono<Activation> lire(String condition, UUID id) {
        return db.sql(LIRE + condition).bind("id", id)
                .map((row, meta) -> new Activation(
                        row.get("entreprise_id", UUID.class), row.get("tenant_id", UUID.class),
                        row.get("organization_id", UUID.class), ModeleMetier.valueOf(row.get("modele", String.class)),
                        row.get("activee_le", Instant.class)))
                .one();
    }

    @Override
    public Mono<Void> supprimer(UUID entrepriseId) {
        return db.sql("DELETE FROM activation_plateforme WHERE entreprise_id = :id").bind("id", entrepriseId).then();
    }

    @Override
    public Mono<Long> compter() {
        return db.sql("SELECT COUNT(*) AS n FROM activation_plateforme")
                .map((row, meta) -> row.get("n", Long.class)).one();
    }

    @Override
    public Flux<ApplicationPublique> applicationsPubliques(UUID organizationId) {
        return db.sql("""
                        SELECT e.id, e.nom, p.description, p.logo_url, p.couleur, p.site_web_url, p.support_email
                        FROM entreprise e JOIN entreprise_profil p ON p.entreprise_id = e.id
                        WHERE e.organization_id = :organisation AND e.cycle_vie = 'ACTIVE'
                          AND p.environnement = 'PRODUCTION' AND p.site_web_url IS NOT NULL AND p.site_web_url <> ''
                          AND NOT EXISTS (SELECT 1 FROM activation_plateforme a WHERE a.entreprise_id = e.id)
                        ORDER BY e.nom""")
                .bind("organisation", organizationId)
                .map((row, meta) -> new ApplicationPublique(row.get("id", UUID.class), row.get("nom", String.class),
                        row.get("description", String.class), row.get("logo_url", String.class),
                        row.get("couleur", String.class), row.get("site_web_url", String.class),
                        row.get("support_email", String.class)))
                .all();
    }
}
