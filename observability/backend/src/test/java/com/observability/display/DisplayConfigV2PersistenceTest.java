package com.observability.display;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.repository.DisplayConfigRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.show-sql=false"})
@Import({DisplayConfigService.class, BackendMetricCatalog.class, DisplayConfigV2PersistenceTest.JsonConfig.class})
class DisplayConfigV2PersistenceTest {
    @TestConfiguration static class JsonConfig { @Bean ObjectMapper objectMapper() { return new ObjectMapper(); } }
    @Autowired DisplayConfigService service;
    @Autowired DisplayConfigRepository repository;
    @Autowired ObjectMapper mapper;
    @Autowired EntityManager entityManager;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired BackendMetricCatalog catalog;

    private DisplayConfigDocument seedCustomizedLegacyDashboard() {
        var previous = DefaultDisplayConfigFactory.create(catalog);
        var zones = previous.dashboard().zones().stream()
                .map(zone -> "A".equals(zone.id()) ? zone.withHidden(true) : zone)
                .toList();
        return service.save(new DisplayConfigDocument(
                1, 0, new DisplayConfigDocument.DashboardSpec(zones), previous.monitor()));
    }

    private ObjectNode upgrade(DisplayConfigDocument original) {
        ObjectNode json = mapper.valueToTree(original);
        json.put("schemaVersion", 2);
        for (var zone : json.path("dashboard").path("zones")) {
            ((ObjectNode) zone).putObject("nameI18n").put("zh-CN", zone.path("name").asText()).put("en-US", "Group " + zone.path("id").asText());
            for (var card : zone.path("cards")) {
                ((ObjectNode) card).put("legacyNamingResolved", true);
                ((ObjectNode) card.path("primary")).putObject("alias").put("zh-CN", "中文别名").put("en-US", "Visitors custom");
                for (var secondary : card.path("secondary")) {
                    ((ObjectNode) secondary).putObject("alias").put("zh-CN", "").put("en-US", "");
                }
            }
        }
        return json;
    }

    private static Path resolveExportedV84Config() {
        for (String candidate : List.of(
                "test/observability/fixtures/display-config/display-config-v84-1795883242993.json",
                "../../test/observability/fixtures/display-config/display-config-v84-1795883242993.json")) {
            Path path = Path.of(candidate);
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        throw new IllegalStateException("Missing test/observability/fixtures/display-config/display-config-v84-1795883242993.json from "
                + Path.of("").toAbsolutePath());
    }

    @Test void persistsBothLanguagesAndPreservesFirstLegacySnapshotAcrossReloads() throws Exception {
        var original = seedCustomizedLegacyDashboard();
        String raw = repository.findById(1L).orElseThrow().getPayloadJson();
        var saved = service.save(mapper.treeToValue(upgrade(original), DisplayConfigDocument.class));
        entityManager.flush(); entityManager.clear();
        var loaded = mapper.valueToTree(service.getOrCreate());
        assertThat(loaded.path("schemaVersion").asInt()).isEqualTo(2);
        assertThat(loaded.at("/dashboard/zones/1/nameI18n/en-US").asText()).isEqualTo("Group A");
        assertThat(loaded.at("/dashboard/zones/1/cards/0/primary/alias/en-US").asText()).isEqualTo("Visitors custom");
        assertThat(loaded.at("/dashboard/zones/1/cards/0/primary/expr").asText()).isEqualTo("USG-001");
        assertThat(entityManager.createNativeQuery("select legacy_payload_json from display_config where id=1", String.class).getSingleResult()).isEqualTo(raw);
        service.save(saved);
        entityManager.flush(); entityManager.clear();
        assertThat(entityManager.createNativeQuery("select legacy_payload_json from display_config where id=1", String.class).getSingleResult()).isEqualTo(raw);
    }

    @Test void importsValidatesAndPersistsExportedV84DisplayConfigLosslessly() throws Exception {
        String exportedJson = Files.readString(resolveExportedV84Config(), StandardCharsets.UTF_8);
        DisplayConfigDocument imported = mapper.readValue(exportedJson, DisplayConfigDocument.class);

        assertThat(imported.schemaVersion()).isEqualTo(2);
        assertThat(imported.version()).isEqualTo(84);
        assertThat(imported.dashboard().zones())
                .extracting(DisplayConfigDocument.ZoneSpec::id)
                .containsExactly("diagnosis", "A", "B", "C", "D", "E");
        assertThat(imported.monitor().hiddenMetricIds()).hasSize(53);

        // Exported document must pass V2 schema, bilingual, formula, and catalog validation directly.
        service.validate(imported);

        // The default dashboard is identical to the export, with the local version and monitor defaults.
        DisplayConfigDocument initial = service.getOrCreate();
        assertThat(initial.schemaVersion()).isEqualTo(2);
        assertThat(initial.dashboard()).isEqualTo(imported.dashboard());
        assertThatThrownBy(() -> service.save(imported))
                .isInstanceOf(DisplayConfigConflictException.class);

        // Re-binding the imported V2 payload onto the current server version restores it losslessly.
        DisplayConfigDocument rebound = new DisplayConfigDocument(
                imported.schemaVersion(),
                initial.version(),
                imported.dashboard(),
                imported.monitor());
        DisplayConfigDocument saved = service.save(rebound);
        entityManager.flush();
        entityManager.clear();

        DisplayConfigDocument reloaded = service.getOrCreate();
        assertThat(reloaded.schemaVersion()).isEqualTo(2);
        assertThat(reloaded.version()).isEqualTo(saved.version()).isEqualTo(initial.version() + 1);
        assertThat(reloaded.dashboard()).isEqualTo(imported.dashboard());
        assertThat(reloaded.monitor()).isEqualTo(imported.monitor());

        var zoneA = reloaded.dashboard().zones().stream().filter(z -> "A".equals(z.id())).findFirst().orElseThrow();
        assertThat(zoneA.nameI18n()).containsEntry("zh-CN", "系统健康").containsEntry("en-US", "System health");
        assertThat(zoneA.cards().get(0).primary().expr()).isEqualTo("USG-003");
        assertThat(zoneA.cards().get(0).primary().alias())
                .containsEntry("zh-CN", "智能体提问次数")
                .containsEntry("en-US", "Questions submitted");

        var zoneB = reloaded.dashboard().zones().stream().filter(z -> "B".equals(z.id())).findFirst().orElseThrow();
        assertThat(zoneB.cards().get(0).primary().expr()).isEqualTo("P95(RUN-003)");
        assertThat(zoneB.cards().get(0).primary().alias())
                .containsEntry("zh-CN", "首个可见内容耗时")
                .containsEntry("en-US", "First visible content(P95)");

        var zoneC = reloaded.dashboard().zones().stream().filter(z -> "C".equals(z.id())).findFirst().orElseThrow();
        assertThat(zoneC.cards()).extracting(DisplayConfigDocument.CardSpec::id)
                .containsExactly("c-empty-rag", "card-1789122177744", "c-feedback");
        assertThat(zoneC.cards().get(1).primary().expr()).isEqualTo("QLT-027");

        var zoneD = reloaded.dashboard().zones().stream().filter(z -> "D".equals(z.id())).findFirst().orElseThrow();
        assertThat(zoneD.cards().get(1).secondary().get(0).alias())
                .containsEntry("zh-CN", "BUS-009")
                .containsEntry("en-US", "");

        var zoneE = reloaded.dashboard().zones().stream().filter(z -> "E".equals(z.id())).findFirst().orElseThrow();
        assertThat(zoneE.hidden()).isTrue();
        assertThat(zoneE.cards().get(0).primary().expr()).isEqualTo("P95(RUN-006)");
        assertThat(zoneE.cards().get(0).primary().alias())
                .containsEntry("zh-CN", "向量检索耗时")
                .containsEntry("en-US", "Vector retrieval latency");

        assertThat(entityManager.createNativeQuery("select legacy_payload_json from display_config where id=1", String.class)
                .getSingleResult()).isNull();
        assertThat(service.getOrCreate().version()).isEqualTo(reloaded.version());
    }

    @Test void rejectsStaleVersionAndLeavesStoredPayloadUntouched() throws Exception {
        var original = service.getOrCreate();
        var upgraded = mapper.treeToValue(upgrade(original), DisplayConfigDocument.class);
        service.save(upgraded);
        entityManager.flush(); entityManager.clear();
        String raw = repository.findById(1L).orElseThrow().getPayloadJson();
        assertThatThrownBy(() -> service.save(upgraded)).isInstanceOf(IllegalStateException.class).hasMessageContaining("version conflict");
        assertThat(repository.findById(1L).orElseThrow().getPayloadJson()).isEqualTo(raw);
    }

    @Test void legacyClientsCannotOverwriteAChangeWithAStaleVersion() {
        var original = service.getOrCreate();
        service.save(original);
        assertThatThrownBy(() -> service.save(original)).isInstanceOf(DisplayConfigConflictException.class);
    }

    @Test void rejectsUnresolvedLegacyNamesAndInvalidSecondaryBeforeWriting() throws Exception {
        var original = service.getOrCreate();
        var json = upgrade(original);
        var card = (ObjectNode) json.at("/dashboard/zones/1/cards/0");
        card.put("title", "旧标题"); card.put("legacyNamingResolved", false);
        ((ObjectNode) card.path("primary")).put("label", "旧标签");
        var unresolved = mapper.treeToValue(json, DisplayConfigDocument.class);
        assertThatThrownBy(() -> service.save(unresolved)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("legacy names");
        card.put("legacyNamingResolved", true);
        ((ObjectNode) card.path("secondary").get(0)).put("expr", "USG-999");
        var invalid = mapper.treeToValue(json, DisplayConfigDocument.class);
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("USG-999");
        assertThat(repository.findById(1L).orElseThrow().getVersion()).isEqualTo(original.version());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simultaneousSavesHaveOneWinnerAndOneVersionConflict() throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var original = tx.execute(status -> service.getOrCreate());
        var document = mapper.treeToValue(upgrade(original), DisplayConfigDocument.class);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> save = () -> {
                start.await();
                try { tx.execute(status -> service.save(document)); return "saved"; }
                catch (DisplayConfigConflictException expected) { return "conflict"; }
            };
            var first = pool.submit(save); var second = pool.submit(save); start.countDown();
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("saved", "conflict");
            Integer storedVersion = tx.execute(status -> repository.findById(1L).orElseThrow().getVersion());
            assertThat(storedVersion).isEqualTo(original.version() + 1);
        } finally {
            pool.shutdownNow();
            tx.executeWithoutResult(status -> repository.deleteAll());
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void legacyMigrationReadWaitsForAnInFlightV2SaveAndCannotOverwriteIt() throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        var original = tx.execute(status -> seedCustomizedLegacyDashboard());
        var legacy = mapper.valueToTree(original);
        var quality = (ObjectNode) legacy.at("/dashboard/zones/3");
        var cards = quality.putArray("cards");
        var old = cards.addObject(); old.put("id", "c-old"); old.put("title", "用户反馈");
        old.putObject("primary").put("expr", "QLT-021").put("label", "点赞率"); old.putArray("secondary");
        var legacyDocument = mapper.treeToValue(legacy, DisplayConfigDocument.class);
        var persisted = tx.execute(status -> service.save(legacyDocument));
        var upgraded = mapper.treeToValue(upgrade(persisted), DisplayConfigDocument.class);
        var savedButUncommitted = new CountDownLatch(1); var commit = new CountDownLatch(1);
        var readEntered = new CountDownLatch(1); var readReturned = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var writer = pool.submit(() -> tx.execute(status -> {
                var result = service.save(upgraded); savedButUncommitted.countDown();
                try { if (!commit.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("commit timeout"); }
                catch (InterruptedException ex) { throw new IllegalStateException(ex); }
                return result;
            }));
            assertThat(savedButUncommitted.await(10, TimeUnit.SECONDS)).isTrue();
            var reader = pool.submit(() -> tx.execute(status -> {
                readEntered.countDown(); var result = service.getOrCreate(); readReturned.countDown(); return result;
            }));
            assertThat(readEntered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(readReturned.await(1, TimeUnit.SECONDS)).as("GET must participate in the row lock protocol").isFalse();
            commit.countDown();
            assertThat(writer.get(10, TimeUnit.SECONDS).schemaVersion()).isEqualTo(2);
            assertThat(reader.get(10, TimeUnit.SECONDS).schemaVersion()).isEqualTo(2);
            assertThat(tx.execute(status -> service.getOrCreate()).schemaVersion()).isEqualTo(2);
        } finally {
            commit.countDown(); pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
            tx.executeWithoutResult(status -> repository.deleteAll());
        }
    }
}
