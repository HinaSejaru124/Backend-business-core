package com.yowyob.businesscore.adapter.in.rest.platform;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import reactor.core.publisher.Flux;
import org.springframework.web.reactive.function.client.WebClient;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Canal de la plateforme maîtresse de bout en bout : vrai serveur, vraie base avec les rôles de production
 * (la RLS s'applique), kernel simulé par WireMock avec de vrais jetons RS256. Ni Redis ni Kafka : les replis
 * sont donc exercés aussi.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class PlateformeTest {

    private static final String CLE = "cle-de-plateforme-pour-les-tests";
    private static final ZoneId ZONE = ZoneId.of("Africa/Douala");
    private static final ParameterizedTypeReference<Map<String, Object>> OBJET = new ParameterizedTypeReference<>() {
    };

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");
    static final WireMockServer KERNEL = new WireMockServer(options().dynamicPort());
    static RSAKey signature;

    @LocalServerPort
    int port;

    WebTestClient client;
    /** Chaque test a son commerçant et son organisation. */
    final UUID tenant = UUID.randomUUID();
    final UUID organisation = UUID.randomUUID();

    @BeforeAll
    static void preparer() throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            s.execute("CREATE ROLE bc_owner LOGIN PASSWORD 'bc_owner'");
            s.execute("CREATE ROLE bc_app LOGIN PASSWORD 'bc_app'");
            s.execute("GRANT CREATE, USAGE ON SCHEMA public TO bc_owner");
            s.execute("GRANT USAGE ON SCHEMA public TO bc_app");
            s.execute("ALTER DEFAULT PRIVILEGES FOR ROLE bc_owner IN SCHEMA public "
                    + "GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO bc_app");
        }
        signature = new RSAKeyGenerator(2048).keyID("kernel").generate();
    }

    @DynamicPropertySource
    static void proprietes(DynamicPropertyRegistry registre) {
        if (!KERNEL.isRunning()) {
            KERNEL.start();
        }
        registre.add("spring.r2dbc.url", () -> "r2dbc:postgresql://%s:%d/%s".formatted(
                POSTGRES.getHost(), POSTGRES.getFirstMappedPort(), POSTGRES.getDatabaseName()));
        registre.add("spring.r2dbc.username", () -> "bc_app");
        registre.add("spring.r2dbc.password", () -> "bc_app");
        registre.add("spring.liquibase.url", POSTGRES::getJdbcUrl);
        registre.add("spring.liquibase.user", () -> "bc_owner");
        registre.add("spring.liquibase.password", () -> "bc_owner");
        registre.add("businesscore.kernel.base-url", KERNEL::baseUrl);
        registre.add("businesscore.kernel.max-retries", () -> "0");
        registre.add("businesscore.platform.key", () -> CLE);
        registre.add("businesscore.admin.emails", () -> "admin@test.local");
        // Ports fermés : Redis et Kafka sont volontairement absents.
        registre.add("spring.data.redis.port", () -> "1");
        registre.add("spring.kafka.bootstrap-servers", () -> "localhost:1");
    }

    @AfterAll
    static void arreter() {
        KERNEL.stop();
    }

    @BeforeEach
    void kernel() {
        client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port)
                .responseTimeout(Duration.ofSeconds(30)).build();
        KERNEL.resetAll();
        KERNEL.stubFor(get(urlEqualTo("/.well-known/jwks.json"))
                .willReturn(okJson(new JWKSet(signature.toPublicJWK()).toString())));
        KERNEL.stubFor(get(urlEqualTo("/api/organizations")).willReturn(okJson("""
                {"success":true,"data":[{"id":"%s","code":"ORG","shortName":"Akwa","longName":"Boulangerie Akwa"}]}"""
                .formatted(organisation))));
        KERNEL.stubFor(get(urlEqualTo("/api/actors/me"))
                .willReturn(okJson("{\"success\":true,\"data\":{\"id\":\"" + UUID.randomUUID() + "\"}}")));
        KERNEL.stubFor(get(urlPathMatching("/api/organizations/.*/agencies"))
                .willReturn(okJson("{\"success\":true,\"data\":[]}")));
    }

    // ─── Accès ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("le canal exige la clé de plateforme : ni jeton de commerçant, ni clé fausse, ni espace absent")
    void le_canal_est_ferme_sans_la_bonne_cle() {
        client.get().uri("/v1/platform/templates").exchange().expectStatus().isUnauthorized();
        client.get().uri("/v1/platform/templates").headers(h -> h.setBearerAuth(jeton(tenant)))
                .exchange().expectStatus().isForbidden();
        client.get().uri("/v1/platform/templates").header("X-BC-Platform-Key", "fausse")
                .header("X-BC-Tenant-Id", tenant.toString()).exchange().expectStatus().isUnauthorized();
        client.get().uri("/v1/platform/templates").header("X-BC-Platform-Key", CLE)
                .exchange().expectStatus().isUnauthorized();
        client.get().uri("/v1/platform/templates").header("X-BC-Platform-Key", CLE)
                .header("X-BC-Tenant-Id", tenant.toString()).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.length()").isEqualTo(7);
        // La clé de plateforme n'ouvre rien d'autre que son canal.
        client.get().uri("/v1/businesses").header("X-BC-Platform-Key", CLE)
                .header("X-BC-Tenant-Id", tenant.toString()).exchange().expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("une session Business Book ouvre la console, sauf si l'administration a bloqué ce développeur")
    void un_developpeur_bloque_n_entre_plus() throws Exception {
        // Aucun compte ici : la première visite le crée, sans deuxième inscription ni deuxième mot de passe.
        console("/v1/auth/me").expectStatus().isOk().expectBody()
                .jsonPath("$.email").isEqualTo(tenant + "@test.local").jsonPath("$.developerId").isNotEmpty();
        console("/v1/business-types").expectStatus().isOk();

        executerSql("UPDATE developer_account SET status = 'SUSPENDED' WHERE kernel_tenant_id = '" + tenant + "'");
        console("/v1/auth/me").expectStatus().isForbidden().expectBody().jsonPath("$.title").isEqualTo("Compte bloqué");
        console("/v1/business-types").expectStatus().isForbidden();
        console("/v1/applications").expectStatus().isForbidden();
        // Son commerce, lui, continue : Business Book a sa propre suspension.
        activer("BOUTIQUE", 201);

        executerSql("UPDATE developer_account SET status = 'ACTIVE' WHERE kernel_tenant_id = '" + tenant + "'");
        console("/v1/business-types").expectStatus().isOk();
    }

    @Test
    @DisplayName("sans Redis, une clé d'application est comptée, le quota s'applique, et l'administration répond")
    void consommation_sans_redis() throws Exception {
        String application = activer("BOUTIQUE", 201).get("id").toString();
        Map<String, Object> moi = corps(console("/v1/auth/me").expectStatus().isOk());
        Map<String, Object> cle = client.post().uri("/v1/applications/" + application + "/api-keys")
                .headers(h -> h.setBearerAuth(jeton(tenant))).contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("name", "Caisse"))
                .exchange().expectStatus().isCreated().expectBody(OBJET).returnResult().getResponseBody();
        for (int i = 0; i < 3; i++) {
            avecCle(moi, cle).expectStatus().isOk().expectBody().jsonPath("$.id").isEqualTo(application);
        }
        console("/v1/dashboard").expectStatus().isOk().expectBody().jsonPath("$.requetesCeMois").isEqualTo(3);

        // Le mois a déjà atteint les 1 000 requêtes du forfait gratuit : la suivante est refusée.
        executerSql("UPDATE api_key_usage_daily SET total = 1000 WHERE api_key_id = '" + cle.get("id") + "'");
        avecCle(moi, cle).expectStatus().isEqualTo(402);

        assertThat(moi).containsEntry("admin", false);
        console("/v1/admin/developers").expectStatus().isForbidden();
        executerSql("UPDATE developer_account SET email = 'admin@test.local' WHERE kernel_tenant_id = '" + tenant + "'");
        console("/v1/auth/me").expectStatus().isOk().expectBody().jsonPath("$.admin").isEqualTo(true);
        console("/v1/admin/developers").expectStatus().isOk();
        console("/v1/inconnue").expectStatus().isNotFound();
    }

    private WebTestClient.ResponseSpec avecCle(Map<String, Object> moi, Map<String, Object> cle) {
        return client.get().uri("/v1/businesses/me").header("X-BC-Client-Id", moi.get("developerId").toString())
                .header("X-BC-Api-Key", cle.get("apiKey").toString()).exchange();
    }

    // ─── Activation ───────────────────────────────────────────────────────

    @Test
    @DisplayName("activer crée une vraie application, et répéter l'appel renvoie la même")
    void activer_est_idempotent() throws Exception {
        Map<String, Object> premiere = activer("RESTAURANT", 201);
        Map<String, Object> seconde = activer("BOUTIQUE", 200);

        assertThat(seconde).containsEntry("id", premiere.get("id")).containsEntry("modele", "RESTAURANT");
        assertThat(premiere).containsEntry("operations", List.of("commande", "reservation"))
                .containsEntry("cycleVie", "ACTIVE").containsEntry("tenantId", tenant.toString());
        assertThat((List<?>) premiere.get("agenda")).hasSize(6);
        appeler(HttpMethod.GET, "/businesses/" + premiere.get("id"), null).expectStatus().isOk().expectBody()
                .jsonPath("$.operations[0]").isEqualTo("commande").jsonPath("$.agenda.length()").isEqualTo(6);
        // Le commerçant retrouve son application dans la console, rattachée à son organisation.
        client.get().uri("/v1/applications").headers(h -> h.setBearerAuth(jeton(tenant))).exchange()
                .expectStatus().isOk().expectBody()
                .jsonPath("$.length()").isEqualTo(1).jsonPath("$[0].id").isEqualTo(premiere.get("id"));
        assertThat(lire("SELECT entreprise_organization_id FROM developer_account WHERE kernel_tenant_id = '" + tenant + "'"))
                .isEqualTo(organisation.toString());
        // Aucune création dans le kernel : l'organisation existait déjà.
        KERNEL.verify(0, postRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("activer l'organisation d'un autre est refusé, et un kernel muet ne crée rien")
    void activer_exige_la_propriete() throws Exception {
        demanderActivation(UUID.randomUUID(), "BOUTIQUE").expectStatus().isForbidden()
                .expectBody().jsonPath("$.violatedRule").isEqualTo("ORGANISATION_NON_POSSEDEE");
        demanderActivation(organisation, "INCONNU").expectStatus().isBadRequest();

        KERNEL.stubFor(get(urlEqualTo("/api/organizations")).willReturn(aResponse().withStatus(503)));
        demanderActivation(organisation, "BOUTIQUE").expectStatus().is5xxServerError();

        assertThat(lire("SELECT count(*) FROM entreprise WHERE tenant_id = '" + tenant + "'")).isEqualTo("0");
        assertThat(lire("SELECT count(*) FROM type_metier WHERE tenant_id = '" + tenant + "'")).isEqualTo("0");
    }

    @Test
    @DisplayName("deux clics simultanés n'ouvrent qu'une activité")
    void activer_deux_fois_en_meme_temps() throws Exception {
        String jeton = jeton(tenant);
        List<Integer> statuts = Flux.range(0, 2).flatMap(i -> WebClient.create("http://localhost:" + port)
                .post().uri("/v1/activations").headers(h -> h.setBearerAuth(jeton))
                .bodyValue(Map.of("organizationId", organisation, "nom", "Akwa", "modele", "BOUTIQUE"))
                .exchangeToMono(r -> r.releaseBody().thenReturn(r.statusCode().value()))).collectList().block();

        assertThat(statuts).containsExactlyInAnyOrder(200, 201);
        assertThat(lire("SELECT count(*) FROM entreprise WHERE tenant_id = '" + tenant + "'")).isEqualTo("1");
    }

    @Test
    @DisplayName("la plateforme ne voit ni l'activité d'un autre commerçant, ni une application créée dans la console")
    void cloisonnement() throws Exception {
        String activite = activer("BOUTIQUE", 201).get("id").toString();
        appeler(HttpMethod.GET, "/businesses/" + activite, null).expectStatus().isOk();
        appelerPour(UUID.randomUUID(), HttpMethod.GET, "/businesses/" + activite, null).expectStatus().isNotFound();

        // Même espace, mais application sans activation : hors de portée du canal.
        executerSql("DELETE FROM activation_plateforme WHERE entreprise_id = '" + activite + "'");
        appeler(HttpMethod.GET, "/businesses/" + activite, null).expectStatus().isNotFound();
        appeler(HttpMethod.DELETE, "/businesses/" + activite, null).expectStatus().isNotFound();
        commander(activite, "cle", Map.of("offreId", UUID.randomUUID())).expectStatus().isNotFound();
    }

    // ─── Commande ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("le montant vient du prix enregistré, jamais de l'appelant")
    void le_montant_est_calcule_par_le_moteur() {
        String activite = activer("BOUTIQUE", 201).get("id").toString();
        UUID pain = UUID.randomUUID();
        UUID gateau = UUID.randomUUID();
        catalogue(activite, article(pain, "Pain complet", "FIXE", 1500), article(gateau, "Pièce montée", "SUR_DEVIS", null));

        Map<String, Object> details = details(commander(activite, "c-1",
                Map.of("offreId", pain, "quantite", 2, "montant", 1, "prixUnitaire", 1, "remisePourcent", 99, "prixAttendu", 1500)));
        assertThat(nombre(details, "montant")).isEqualByComparingTo("3000");
        assertThat(nombre(details, "prixUnitaire")).isEqualByComparingTo("1500");
        assertThat(details).doesNotContainKeys("remisePourcent", "montantAvantRemise").containsEntry("devise", "XAF");

        commander(activite, "c-2", Map.of("offreId", pain, "prixAttendu", 1200)).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.violatedRule").isEqualTo("PRIX_MODIFIE")
                .jsonPath("$.detail").isEqualTo("Le prix de cette offre a changé : il est maintenant de 1 500 FCFA.");
        commander(activite, "c-3", Map.of("offreId", gateau)).expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.violatedRule").isEqualTo("OFFRE_SUR_DEVIS");
        commander(activite, "c-4", Map.of("offreId", UUID.randomUUID())).expectStatus().isNotFound();
        commander(activite, "c-5", Map.of("offreId", "nimporte")).expectStatus().isBadRequest();
        commander(activite, "c-6", Map.of("offreId", pain, "quantite", 0)).expectStatus().isBadRequest();
        commander(activite, "c-7", Map.of("offreId", pain, "quantite", "deux")).expectStatus().isBadRequest();
        appeler(HttpMethod.POST, "/businesses/" + activite + "/operations/commande:execute",
                Map.of("parametres", Map.of("offreId", pain))).expectStatus().isBadRequest();
    }

    @Test
    @DisplayName("répéter une commande rend le même résultat sans la refaire")
    void rejeu() {
        String activite = activer("BOUTIQUE", 201).get("id").toString();
        UUID pain = UUID.randomUUID();
        catalogue(activite, article(pain, "Pain", "FIXE", 500));

        Map<String, Object> premier = corps(commander(activite, "meme-cle", Map.of("offreId", pain, "quantite", 3)));
        catalogue(activite, article(pain, "Pain", "FIXE", 800));
        Map<String, Object> second = corps(commander(activite, "meme-cle", Map.of("offreId", pain, "quantite", 3)));

        assertThat(second.get("traceId")).isEqualTo(premier.get("traceId"));
        assertThat(nombre((Map<?, ?>) second.get("details"), "montant")).isEqualByComparingTo("1500");
        appeler(HttpMethod.GET, "/businesses/" + activite + "/traces", null).expectStatus().isOk().expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].details.quantite").isEqualTo(3)
                .jsonPath("$[0].transactionKernelId").isEmpty();
        // La même clé pour un autre acte est une erreur de l'appelant.
        executer(activite, "devis", "meme-cle", Map.of()).expectStatus().isEqualTo(409);
    }

    @Test
    @DisplayName("les règles du commerçant refusent, remisent et alertent, avec un message lisible")
    void regles() {
        String activite = activer("BOUTIQUE", 201).get("id").toString();
        UUID pain = UUID.randomUUID();
        catalogue(activite, article(pain, "Pain", "FIXE", 1000));
        String minimum = regle(activite, "MONTANT_MINIMUM", "commande", 2000, null);
        regle(activite, "REMISE_QUANTITE", "commande", 5, 5);
        regle(activite, "REMISE_MONTANT", "commande", 10000, 10);
        regle(activite, "ALERTE_MONTANT", "commande", 20000, null);

        String refus = (String) commander(activite, "r-1", Map.of("offreId", pain, "quantite", 1))
                .expectStatus().isEqualTo(422).expectBody(OBJET).returnResult().getResponseBody().get("detail");
        assertThat(refus).contains("Montant minimum : 2 000 FCFA");

        Map<String, Object> sansRemise = details(commander(activite, "r-2", Map.of("offreId", pain, "quantite", 2)));
        assertThat(nombre(sansRemise, "montant")).isEqualByComparingTo("2000");
        assertThat(sansRemise).doesNotContainKey("regles");

        // 12 pains : les deux remises s'appliquent, seule la plus forte est accordée.
        Map<String, Object> remise = details(commander(activite, "r-3", Map.of("offreId", pain, "quantite", 12)));
        assertThat(nombre(remise, "montantAvantRemise")).isEqualByComparingTo("12000");
        assertThat(nombre(remise, "montant")).isEqualByComparingTo("10800");
        assertThat(nombre(remise, "remisePourcent")).isEqualByComparingTo("10");
        assertThat((List<?>) remise.get("regles")).hasSize(1);

        Map<String, Object> alerte = details(commander(activite, "r-4", Map.of("offreId", pain, "quantite", 30)));
        assertThat(alerte.get("regles").toString()).contains("ALERTER").contains("AJUSTER");

        appeler(HttpMethod.GET, "/businesses/" + activite, null).expectBody()
                .jsonPath("$.regles.length()").isEqualTo(4)
                .jsonPath("$.regles[?(@.type=='REMISE_MONTANT')].remise").isEqualTo(10);
        appeler(HttpMethod.DELETE, "/businesses/" + activite + "/rules/" + minimum, null).expectStatus().isNoContent();
        commander(activite, "r-5", Map.of("offreId", pain, "quantite", 1)).expectStatus().isOk();

        appeler(HttpMethod.POST, "/businesses/" + activite + "/rules",
                Map.of("type", "REMISE_MONTANT", "operation", "commande", "seuil", 100, "remise", 150)).expectStatus().isBadRequest();
        appeler(HttpMethod.POST, "/businesses/" + activite + "/rules",
                Map.of("type", "MONTANT_MINIMUM", "operation", "devis", "seuil", 100)).expectStatus().isBadRequest();
        appeler(HttpMethod.POST, "/businesses/" + activite + "/rules",
                Map.of("type", "AVANCEE", "operation", "commande", "seuil", 100)).expectStatus().isBadRequest();
    }

    // ─── Réservation ──────────────────────────────────────────────────────

    @Test
    @DisplayName("la dernière place demandée deux fois en même temps n'est donnée qu'une fois")
    void derniere_place() {
        String activite = activer("SANTE", 201).get("id").toString();
        UUID consultation = UUID.randomUUID();
        catalogue(activite, article(consultation, "Consultation", "FIXE", 10000));
        LocalDate lundi = LocalDate.now(ZONE).plusDays(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));

        List<Map<String, Object>> creneaux = creneaux(activite, lundi, 60);
        assertThat(creneaux).hasSize(17); // 8 h à 17 h, un départ toutes les 30 min, 1 h de consultation
        String neufHeures = lundi + "T09:00:00+01:00";

        List<Integer> statuts = Flux.range(0, 8).flatMap(i -> WebClient.create("http://localhost:" + port)
                .post().uri("/v1/platform/businesses/{id}/operations/reservation:execute", activite)
                .header("X-BC-Platform-Key", CLE).header("X-BC-Tenant-Id", tenant.toString())
                .header("Idempotency-Key", "resa-" + i)
                .bodyValue(Map.of("parametres", Map.of("offreId", consultation, "creneau", neufHeures, "dureeMinutes", 60)))
                .exchangeToMono(r -> r.releaseBody().thenReturn(r.statusCode().value()))).collectList().block();
        assertThat(statuts).containsOnlyOnce(200);
        assertThat(statuts.stream().filter(s -> s == 409)).hasSize(7);

        // 9 h est pris jusqu'à 10 h : 8 h 30 et 9 h 30 ne tiennent plus non plus, 10 h reste libre.
        Map<String, Integer> places = new HashMap<>();
        creneaux(activite, lundi, 60).forEach(c -> places.put(c.get("debut").toString().substring(11, 16), (Integer) c.get("placesLibres")));
        assertThat(places).containsEntry("08:00", 1).containsEntry("08:30", 0).containsEntry("09:00", 0)
                .containsEntry("09:30", 0).containsEntry("10:00", 1);
    }

    @Test
    @DisplayName("annuler rend le créneau, et un horaire non proposé est refusé")
    void annulation_et_horaires() {
        String activite = activer("ARTISAN", 201).get("id").toString();
        LocalDate lundi = LocalDate.now(ZONE).plusDays(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        appeler(HttpMethod.PUT, "/businesses/" + activite + "/schedule", Map.of("plages", List.of(
                Map.of("jour", 1, "debut", "09:00", "fin", "12:00", "pasMinutes", 60, "places", 1)))).expectStatus().isOk();

        Map<String, Object> resa = details(executer(activite, "reservation", "a-1", Map.of("creneau", lundi + "T09:00:00+01:00")));
        assertThat(resa).containsKey("reservationId").doesNotContainKey("montant");
        assertThat(resa.get("creneauFin").toString()).startsWith(lundi + "T10:00");
        executer(activite, "reservation", "a-2", Map.of("creneau", lundi + "T09:00:00+01:00")).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.violatedRule").isEqualTo("CRENEAU_COMPLET");

        for (int i = 0; i < 2; i++) { // annuler deux fois ne libère pas deux places
            appeler(HttpMethod.POST, "/businesses/" + activite + "/bookings/" + resa.get("reservationId") + ":cancel", null)
                    .expectStatus().isNoContent();
        }
        executer(activite, "reservation", "a-3", Map.of("creneau", lundi + "T09:00:00+01:00")).expectStatus().isOk();

        refus(executer(activite, "reservation", "a-4", Map.of("creneau", lundi + "T09:15:00+01:00")), "CRENEAU_HORS_HORAIRES");
        refus(executer(activite, "reservation", "a-5", Map.of("creneau", lundi + "T12:00:00+01:00")), "CRENEAU_HORS_HORAIRES");
        refus(executer(activite, "reservation", "a-6", Map.of("creneau", lundi.plusDays(1) + "T09:00:00+01:00")), "CRENEAU_HORS_HORAIRES");
        refus(executer(activite, "reservation", "a-7", Map.of("creneau", "2020-01-06T09:00:00+01:00")), "CRENEAU_PASSE");
        LocalDate dansUnAn = lundi.plusYears(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        refus(executer(activite, "reservation", "a-8", Map.of("creneau", dansUnAn + "T09:00:00+01:00")), "CRENEAU_TROP_LOIN");
        executer(activite, "reservation", "a-9", Map.of("creneau", "demain")).expectStatus().isBadRequest();
        executer(activite, "reservation", "a-10", Map.of()).expectStatus().isBadRequest();

        appeler(HttpMethod.PUT, "/businesses/" + activite + "/schedule", Map.of("plages", List.of(
                Map.of("jour", 1, "debut", "09:00", "fin", "12:00", "pasMinutes", 60, "places", 1),
                Map.of("jour", 1, "debut", "11:00", "fin", "14:00", "pasMinutes", 60, "places", 1)))).expectStatus().isBadRequest();
        appeler(HttpMethod.PUT, "/businesses/" + activite + "/schedule", Map.of("plages", List.of(
                Map.of("jour", 9, "debut", "09:00", "fin", "12:00", "pasMinutes", 60, "places", 1)))).expectStatus().isBadRequest();
        assertThat(creneaux(activite, lundi, null)).hasSize(3);
    }

    // ─── Vie de l'activité ────────────────────────────────────────────────

    @Test
    @DisplayName("en pause rien ne passe ; fermée puis rouverte, elle repart avec les mêmes articles")
    void pause_fermeture_reouverture() throws Exception {
        String activite = activer("BOUTIQUE", 201).get("id").toString();
        UUID pain = UUID.randomUUID();
        catalogue(activite, article(pain, "Pain", "FIXE", 500));

        cycleVie(activite, "SUSPENDUE").expectStatus().isNoContent();
        refusPause(activite, pain);
        cycleVie(activite, "FERMEE").expectStatus().isBadRequest();
        cycleVie(activite, "ACTIVE").expectStatus().isNoContent();
        commander(activite, "p-2", Map.of("offreId", pain)).expectStatus().isOk();

        appeler(HttpMethod.DELETE, "/businesses/" + activite, null).expectStatus().isNoContent();
        commander(activite, "p-3", Map.of("offreId", pain)).expectStatus().isNotFound();
        assertThat(lire("SELECT cycle_vie FROM entreprise WHERE id = '" + activite + "'")).isEqualTo("FERMEE");
        assertThat(lire("SELECT count(*) FROM trace_operation WHERE entreprise_id = '" + activite + "'")).isEqualTo("1");

        String nouvelle = activer("RESTAURANT", 201).get("id").toString();
        assertThat(nouvelle).isNotEqualTo(activite);
        catalogue(nouvelle, article(pain, "Pain", "FIXE", 500));
        commander(nouvelle, "p-4", Map.of("offreId", pain)).expectStatus().isOk();
        // Le kernel n'a jamais été touché par la vie de l'activité.
        KERNEL.verify(0, postRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("un article retiré n'est plus commandable, un catalogue invalide n'écrit rien")
    void catalogue_atomique() {
        String activite = activer("BOUTIQUE", 201).get("id").toString();
        UUID pain = UUID.randomUUID();
        UUID croissant = UUID.randomUUID();
        catalogue(activite, article(pain, "Pain", "FIXE", 500));
        appeler(HttpMethod.PUT, "/businesses/" + activite + "/offers", Map.of("articles", List.of(
                article(croissant, "Croissant", "FIXE", 300), article(pain, "Pain", "FIXE", 0)))).expectStatus().isEqualTo(422);
        commander(activite, "k-1", Map.of("offreId", croissant)).expectStatus().isNotFound();
        commander(activite, "k-2", Map.of("offreId", pain, "prixAttendu", 500)).expectStatus().isOk();

        for (int i = 0; i < 2; i++) {
            appeler(HttpMethod.DELETE, "/businesses/" + activite + "/offers/" + pain, null).expectStatus().isNoContent();
        }
        commander(activite, "k-3", Map.of("offreId", pain)).expectStatus().isNotFound();
    }

    @Test
    @DisplayName("seules les applications en production avec une adresse web sont montrées au public")
    void vitrine() throws Exception {
        String activite = activer("BOUTIQUE", 201).get("id").toString();
        UUID application = UUID.randomUUID();
        executerSql("""
                INSERT INTO entreprise (id, tenant_id, type_metier_id, version_type_id, numero_version, organization_id, nom, cycle_vie)
                SELECT '%s', tenant_id, type_metier_id, version_type_id, numero_version, organization_id, 'PharmaCore', 'ACTIVE'
                FROM entreprise WHERE id = '%s'""".formatted(application, activite));
        executerSql("""
                INSERT INTO entreprise_profil (entreprise_id, tenant_id, environnement, site_web_url, description)
                VALUES ('%s', '%s', 'SANDBOX', 'https://pharmacore.example', 'Gestion de pharmacie')"""
                .formatted(application, tenant));
        String url = "/organizations/" + organisation + "/applications";
        appeler(HttpMethod.GET, url, null).expectStatus().isOk().expectBody().jsonPath("$.length()").isEqualTo(0);

        executerSql("UPDATE entreprise_profil SET environnement = 'PRODUCTION' WHERE entreprise_id = '" + application + "'");
        appeler(HttpMethod.GET, url, null).expectBody().jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].nom").isEqualTo("PharmaCore");
        appelerPour(UUID.randomUUID(), HttpMethod.GET, url, null).expectBody().jsonPath("$.length()").isEqualTo(0);
    }

    @Test
    @DisplayName("Chaque onglet de la fiche d'une application répond, et les opérations se relisent par version")
    void onglets_de_la_console() throws Exception {
        String application = activer("BOUTIQUE", 201).get("id").toString();
        for (String onglet : List.of("profile", "contract", "rules", "operations", "actors", "config", "traces")) {
            console("/v1/applications/" + application + "/" + onglet).expectStatus().isOk();
        }
        // Les transactions se lisent dans le kernel, absent ici : l'erreur le dit, au lieu d'une page vide
        console("/v1/applications/" + application + "/transactions").expectStatus().isEqualTo(502);
        console("/v1/applications/" + application + "/operations").expectBody().jsonPath("$[0].nom").isEqualTo("commande");

        String type = "/v1/business-types/" + creer("/v1/business-types", Map.of("code", "PARKING", "nom", "Parking")).get("id");
        client.post().uri(type + "/publish").headers(h -> h.setBearerAuth(jeton(tenant))).exchange().expectStatus().is2xxSuccessful();
        String version = type + "/versions/" + creer(type + "/versions", Map.of()).get("numero");
        creer(version + "/roles", Map.of("code", "GARDIEN", "categorie", "OPERATEUR"));
        for (String nom : List.of("sortie", "entree")) {
            creer(version + "/operations", Map.of("nom", nom, "roleDeclencheur", nom.equals("entree") ? "GARDIEN" : " ", "declencheurRegles", "AVANT_VENTE",
                    "etapes", List.of(Map.of("ordre", 0, "typeEtape", "EVALUER_REGLES"))));
        }
        console(version + "/operations").expectStatus().isOk().expectBody()
                .jsonPath("$.length()").isEqualTo(2)
                .jsonPath("$[0].nom").isEqualTo("entree")
                .jsonPath("$[0].roleDeclencheur").isEqualTo("GARDIEN")
                .jsonPath("$[0].etapes[0].typeEtape").isEqualTo("EVALUER_REGLES")
                .jsonPath("$[1].roleDeclencheur").isEmpty();
        console(type + "/versions/9/operations").expectStatus().isNotFound();
        client.get().uri(version + "/operations").headers(h -> h.setBearerAuth(jeton(UUID.randomUUID()))).exchange()
                .expectStatus().is4xxClientError();
    }

    // ─── Outils ───────────────────────────────────────────────────────────

    /** Création depuis la console, avec la session du développeur. */
    private Map<String, Object> creer(String chemin, Map<String, Object> corps) {
        return client.post().uri(chemin).headers(h -> h.setBearerAuth(jeton(tenant))).contentType(MediaType.APPLICATION_JSON)
                .bodyValue(corps).exchange().expectStatus().isCreated().expectBody(OBJET).returnResult().getResponseBody();
    }

    private WebTestClient.ResponseSpec console(String chemin) {
        return client.get().uri(chemin).headers(h -> h.setBearerAuth(jeton(tenant))).exchange();
    }

    private Map<String, Object> activer(String modele, int statut) {
        return demanderActivation(organisation, modele).expectStatus().isEqualTo(statut)
                .expectBody(OBJET).returnResult().getResponseBody();
    }

    private WebTestClient.ResponseSpec demanderActivation(UUID org, String modele) {
        return client.post().uri("/v1/activations").headers(h -> h.setBearerAuth(jeton(tenant)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("organizationId", org, "nom", "Boulangerie Akwa", "modele", modele)).exchange();
    }

    private WebTestClient.ResponseSpec appeler(HttpMethod methode, String chemin, Object corps) {
        return appelerPour(tenant, methode, chemin, corps);
    }

    private WebTestClient.ResponseSpec appelerPour(UUID pour, HttpMethod methode, String chemin, Object corps) {
        WebTestClient.RequestBodySpec requete = client.method(methode).uri("/v1/platform" + chemin)
                .header("X-BC-Platform-Key", CLE).header("X-BC-Tenant-Id", pour.toString());
        return corps == null ? requete.exchange() : requete.contentType(MediaType.APPLICATION_JSON).bodyValue(corps).exchange();
    }

    private WebTestClient.ResponseSpec executer(String activite, String operation, String cle, Map<String, Object> parametres) {
        return client.post().uri("/v1/platform/businesses/{id}/operations/{op}:execute", activite, operation)
                .header("X-BC-Platform-Key", CLE).header("X-BC-Tenant-Id", tenant.toString())
                .header("Idempotency-Key", cle).contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("parametres", parametres)).exchange();
    }

    private WebTestClient.ResponseSpec commander(String activite, String cle, Map<String, Object> parametres) {
        return executer(activite, "commande", cle, parametres);
    }

    private void catalogue(String activite, Object... articles) {
        appeler(HttpMethod.PUT, "/businesses/" + activite + "/offers", Map.of("articles", List.of(articles)))
                .expectStatus().isNoContent();
    }

    private static Map<String, Object> article(UUID id, String nom, String formePrix, Integer prix) {
        Map<String, Object> article = new HashMap<>(Map.of("id", id, "nom", nom, "formePrix", formePrix));
        article.put("prix", prix);
        return article;
    }

    private String regle(String activite, String type, String operation, int seuil, Integer remise) {
        Map<String, Object> regle = new HashMap<>(Map.of("type", type, "operation", operation, "seuil", seuil));
        regle.put("remise", remise);
        return appeler(HttpMethod.POST, "/businesses/" + activite + "/rules", regle).expectStatus().isCreated()
                .expectBody(OBJET).returnResult().getResponseBody().get("id").toString();
    }

    private List<Map<String, Object>> creneaux(String activite, LocalDate jour, Integer duree) {
        return appeler(HttpMethod.GET, "/businesses/" + activite + "/slots?date=" + jour + (duree == null ? "" : "&duree=" + duree), null)
                .expectStatus().isOk().expectBody(new ParameterizedTypeReference<List<Map<String, Object>>>() {
                }).returnResult().getResponseBody();
    }

    private WebTestClient.ResponseSpec cycleVie(String activite, String cible) {
        return appeler(HttpMethod.PUT, "/businesses/" + activite + "/lifecycle", Map.of("cycleVie", cible));
    }

    private void refusPause(String activite, UUID article) {
        commander(activite, "p-1", Map.of("offreId", article)).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.violatedRule").isEqualTo("ENTREPRISE_NON_ACTIVE");
    }

    private static void refus(WebTestClient.ResponseSpec reponse, String regle) {
        reponse.expectStatus().isEqualTo(422).expectBody().jsonPath("$.violatedRule").isEqualTo(regle);
    }

    private static Map<String, Object> corps(WebTestClient.ResponseSpec reponse) {
        return reponse.expectStatus().isOk().expectBody(OBJET).returnResult().getResponseBody();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> details(WebTestClient.ResponseSpec reponse) {
        return (Map<String, Object>) corps(reponse).get("details");
    }

    private static BigDecimal nombre(Map<?, ?> details, String cle) {
        return new BigDecimal(String.valueOf(details.get(cle)));
    }

    private static String jeton(UUID tenant) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signature.getKeyID()).build(),
                    new JWTClaimsSet.Builder().subject("user-" + tenant).claim("tid", tenant.toString())
                            .claim("actor", UUID.randomUUID().toString()).claim("email", tenant + "@test.local")
                            .jwtID(UUID.randomUUID().toString()).issueTime(new Date())
                            .expirationTime(Date.from(Instant.now().plusSeconds(900))).build());
            jwt.sign(new RSASSASigner(signature));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Lecture directe, hors RLS, pour vérifier ce qui est vraiment en base. */
    private static String lire(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            return r.next() ? r.getString(1) : null;
        }
    }

    private static void executerSql(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }
}
