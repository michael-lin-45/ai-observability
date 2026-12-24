package com.observability.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessMigration;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AccessMigrationRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.service.SettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Staged migration engine from legacy obs_user_system_scope to paired obs_user_scope_pair (Topic 87 §3.2).
 * Enforces baseline watermark capture, idempotent legacy expansion, zero-diff shadow comparison, and cutover gate.
 */
@Service
public class AccessMigrationService {

    private final AuthUserRepository userRepository;
    private final UserSystemScopeRepository userSystemScopeRepository;
    private final UserScopePairRepository userScopePairRepository;
    private final AccessMigrationRepository migrationRepository;
    private final PairedAccessService pairedAccessService;
    private final AccessRevisionService accessRevisionService;
    private final SecurityAuditService auditService;
    private final ObjectMapper objectMapper;
    private SettingsService settingsService;

    public AccessMigrationService(AuthUserRepository userRepository,
                                  UserSystemScopeRepository userSystemScopeRepository,
                                  UserScopePairRepository userScopePairRepository,
                                  AccessMigrationRepository migrationRepository,
                                  PairedAccessService pairedAccessService,
                                  AccessRevisionService accessRevisionService,
                                  SecurityAuditService auditService,
                                  ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.userSystemScopeRepository = userSystemScopeRepository;
        this.userScopePairRepository = userScopePairRepository;
        this.migrationRepository = migrationRepository;
        this.pairedAccessService = pairedAccessService;
        this.accessRevisionService = accessRevisionService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    void setSettingsService(SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    public record UserPairKey(Long userId, String permissionCode, String systemKey) implements Comparable<UserPairKey> {
        private static final Comparator<UserPairKey> ORDER = Comparator
                .comparing(UserPairKey::userId, Comparator.nullsLast(Long::compareTo))
                .thenComparing(UserPairKey::permissionCode, Comparator.nullsLast(String::compareTo))
                .thenComparing(UserPairKey::systemKey, Comparator.nullsLast(String::compareTo));

        @Override
        public int compareTo(UserPairKey other) {
            return ORDER.compare(this, other);
        }
    }

    public record BaselineReport(
            String batchId,
            long sourceWatermark,
            String baselineDigest,
            int userCount,
            int totalPairs,
            String status) {
    }

    public record ExpandReport(
            String batchId,
            int insertedCount,
            int skippedCount,
            String status) {
    }

    public record ShadowDiffEntry(
            Long userId,
            String permissionCode,
            String systemKey,
            String source) {
    }

    public record ShadowDiffReport(
            String batchId,
            long sourceWatermark,
            long currentWatermark,
            boolean passed,
            int addedCount,
            int lostCount,
            List<ShadowDiffEntry> addedDetails,
            List<ShadowDiffEntry> lostDetails,
            String status) {
    }

    public record CutoverReport(
            String batchId,
            String status,
            long accessRevision,
            Instant completedAt) {
    }

    @Transactional
    public BaselineReport captureBaseline(CurrentUserPrincipal actor) {
        long watermark = accessRevisionService.currentAccessRevision();
        Set<String> activeSystems = pairedAccessService.activeRegisteredSystems();
        List<AuthUser> allUsers = userRepository.findAll().stream()
                .sorted(Comparator.comparing(AuthUser::getId))
                .toList();

        TreeSet<UserPairKey> baselinePairs = new TreeSet<>();
        Map<Long, List<String>> rollupByUser = new LinkedHashMap<>();
        for (AuthUser user : allUsers) {
            Set<PairedAccessService.AccessPair> pairs = pairedAccessService.computeLegacyBaselinePairs(user, activeSystems);
            TreeSet<String> userSystems = new TreeSet<>();
            for (PairedAccessService.AccessPair pair : pairs) {
                baselinePairs.add(new UserPairKey(user.getId(), pair.permissionCode(), pair.systemKey()));
                userSystems.add(pair.systemKey());
            }
            List<String> rollup = userSystems.stream()
                    .filter(s -> settingsService == null || settingsService.isIncludedInAll(s))
                    .toList();
            rollupByUser.put(user.getId(), rollup);
        }

        String digest = computeDigest(watermark, baselinePairs, rollupByUser);
        String batchId = "mig-" + UUID.randomUUID();
        Instant now = Instant.now();

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("userCount", allUsers.size());
        detail.put("totalPairs", baselinePairs.size());
        detail.put("rollupRevision", accessRevisionService.currentRollupRevision());

        migrationRepository.saveAndFlush(ObsAccessMigration.builder()
                .batchId(batchId)
                .status(ObsAccessMigration.STATUS_BASELINE_CAPTURED)
                .sourceWatermark(watermark)
                .baselineDigest(digest)
                .addedCount(0)
                .lostCount(0)
                .detailJson(toJson(detail))
                .startedAt(now)
                .build());

        auditService.record(actor, "ACCESS_MIGRATION_BASELINE", "ACCESS_MIGRATION",
                batchId, "SUCCESS", Map.of("batchId", batchId, "accessRevision", watermark), null);

        return new BaselineReport(batchId, watermark, digest, allUsers.size(),
                baselinePairs.size(), ObsAccessMigration.STATUS_BASELINE_CAPTURED);
    }

    @Transactional
    public ExpandReport expandLegacyPairs(CurrentUserPrincipal actor, String batchId) {
        ObsAccessMigration batch = requireBatch(batchId);
        List<AuthUser> allUsers = userRepository.findAll().stream()
                .sorted(Comparator.comparing(AuthUser::getId))
                .toList();
        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();

        int inserted = 0;
        int skipped = 0;
        for (AuthUser user : allUsers) {
            if (user.getId() == null) {
                continue;
            }
            List<ObsUserSystemScope> legacyRows = userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(user.getId());
            if (legacyRows.isEmpty() || user.getRoles() == null) {
                continue;
            }
            for (ObsUserSystemScope legacy : legacyRows) {
                String systemKey = legacy.getSystemKey();
                if (systemKey == null || systemKey.isBlank()
                        || SystemScopeBootstrap.SEEDED_MARKER.equals(systemKey.trim())) {
                    continue;
                }
                String sourceId = "legacy:" + legacy.getId();
                for (AuthRole role : user.getRoles()) {
                    if (role == null || role.getId() == null || role.getPermissions() == null) {
                        continue;
                    }
                    for (AuthPermission perm : role.getPermissions()) {
                        if (perm == null || perm.getCode() == null) {
                            continue;
                        }
                        boolean exists = userScopePairRepository
                                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                                        user.getId(), systemKey, perm.getCode(),
                                        ObsUserScopePair.SOURCE_LEGACY_COMPAT, sourceId, role.getId())
                                .isPresent();
                        if (exists) {
                            skipped++;
                            continue;
                        }
                        userScopePairRepository.save(ObsUserScopePair.builder()
                                .userId(user.getId())
                                .systemKey(systemKey)
                                .permissionCode(perm.getCode())
                                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                                .sourceId(sourceId)
                                .sourceRoleId(role.getId())
                                .status(ObsUserScopePair.STATUS_ACTIVE)
                                .grantedBy(actorName)
                                .createdAt(now)
                                .build());
                        inserted++;
                    }
                }
            }
        }
        userScopePairRepository.flush();

        batch.setStatus(ObsAccessMigration.STATUS_EXPANDED);
        migrationRepository.saveAndFlush(batch);

        auditService.record(actor, "ACCESS_MIGRATION_EXPANDED", "ACCESS_MIGRATION",
                batchId, "SUCCESS", Map.of("batchId", batchId, "addedCount", inserted), null);

        return new ExpandReport(batchId, inserted, skipped, batch.getStatus());
    }

    @Transactional
    public ShadowDiffReport runShadowDiff(CurrentUserPrincipal actor,
                                          String batchId,
                                          List<ShadowDiffEntry> injectedAdded,
                                          List<ShadowDiffEntry> injectedLost) {
        ObsAccessMigration batch = requireBatch(batchId);
        long currentWatermark = accessRevisionService.currentAccessRevision();
        if (batch.getSourceWatermark() <= 0 || currentWatermark != batch.getSourceWatermark()) {
            throw SecurityAdminException.conflict("MIGRATION_WATERMARK_DRIFTED",
                    Map.of("baselineWatermark", batch.getSourceWatermark(), "currentWatermark", currentWatermark));
        }

        Set<String> activeSystems = pairedAccessService.activeRegisteredSystems();
        List<AuthUser> allUsers = userRepository.findAll().stream()
                .sorted(Comparator.comparing(AuthUser::getId))
                .toList();

        TreeSet<UserPairKey> legacySet = new TreeSet<>();
        TreeSet<UserPairKey> pairedSet = new TreeSet<>();
        Map<UserPairKey, String> pairedSourceSummary = new LinkedHashMap<>();

        for (AuthUser user : allUsers) {
            Set<PairedAccessService.AccessPair> legacyPairs = pairedAccessService.computeLegacyBaselinePairs(user, activeSystems);
            for (PairedAccessService.AccessPair p : legacyPairs) {
                legacySet.add(new UserPairKey(user.getId(), p.permissionCode(), p.systemKey()));
            }
            PairedAccessService.EffectiveAccessResolution resolution = pairedAccessService.resolveEntity(user);
            for (Map.Entry<PairedAccessService.AccessPair, List<PairedAccessService.AccessSource>> entry
                    : resolution.pairSources().entrySet()) {
                // Compare legacy-origin and SUPER_ADMIN grants against the legacy baseline;
                // native P1 grants (ROLE / USER_DIRECT) are intentional new-model grants, not migration drift.
                List<PairedAccessService.AccessSource> legacyOriginSources = entry.getValue().stream()
                        .filter(src -> ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(src.sourceKind())
                                || PairedAccessService.SOURCE_LEGACY_UNMIGRATED.equals(src.sourceKind())
                                || PairedAccessService.SOURCE_SUPER_ADMIN.equals(src.sourceKind()))
                        .toList();
                if (legacyOriginSources.isEmpty()) {
                    continue;
                }
                UserPairKey key = new UserPairKey(user.getId(), entry.getKey().permissionCode(), entry.getKey().systemKey());
                pairedSet.add(key);
                pairedSourceSummary.put(key, legacyOriginSources.get(0).sourceKind());
            }
        }

        List<ShadowDiffEntry> addedDetails = new ArrayList<>();
        for (UserPairKey key : pairedSet) {
            if (!legacySet.contains(key)) {
                addedDetails.add(new ShadowDiffEntry(key.userId(), key.permissionCode(), key.systemKey(),
                        pairedSourceSummary.getOrDefault(key, "PAIRED")));
            }
        }
        List<ShadowDiffEntry> lostDetails = new ArrayList<>();
        for (UserPairKey key : legacySet) {
            if (!pairedSet.contains(key)) {
                lostDetails.add(new ShadowDiffEntry(key.userId(), key.permissionCode(), key.systemKey(), "LEGACY"));
            }
        }

        // Fault injection support for A01 verification.
        if (injectedAdded != null) {
            addedDetails.addAll(injectedAdded);
        }
        if (injectedLost != null) {
            lostDetails.addAll(injectedLost);
        }

        boolean passed = addedDetails.isEmpty() && lostDetails.isEmpty();
        batch.setAddedCount(addedDetails.size());
        batch.setLostCount(lostDetails.size());
        batch.setStatus(passed ? ObsAccessMigration.STATUS_SHADOW_PASSED : ObsAccessMigration.STATUS_SHADOW_FAILED);
        batch.setDetailJson(toJson(Map.of("addedDetails", addedDetails, "lostDetails", lostDetails)));
        migrationRepository.saveAndFlush(batch);

        auditService.record(actor, "ACCESS_MIGRATION_SHADOW_DIFF", "ACCESS_MIGRATION",
                batchId, passed ? "SUCCESS" : "FAILURE",
                Map.of("batchId", batchId, "addedCount", addedDetails.size(), "lostCount", lostDetails.size()), null);

        return new ShadowDiffReport(
                batchId,
                batch.getSourceWatermark(),
                currentWatermark,
                passed,
                addedDetails.size(),
                lostDetails.size(),
                List.copyOf(addedDetails),
                List.copyOf(lostDetails),
                batch.getStatus());
    }

    @Transactional
    public CutoverReport cutover(CurrentUserPrincipal actor, String batchId) {
        ObsAccessMigration batch = requireBatch(batchId);
        if (!ObsAccessMigration.STATUS_SHADOW_PASSED.equals(batch.getStatus())
                || batch.getAddedCount() != 0 || batch.getLostCount() != 0) {
            throw SecurityAdminException.conflict("MIGRATION_SHADOW_DIFF_NOT_PASSED",
                    Map.of("addedCount", batch.getAddedCount(), "lostCount", batch.getLostCount(),
                            "status", batch.getStatus()));
        }
        long currentWatermark = accessRevisionService.currentAccessRevision();
        if (batch.getSourceWatermark() <= 0 || currentWatermark != batch.getSourceWatermark()) {
            throw SecurityAdminException.conflict("MIGRATION_WATERMARK_DRIFTED",
                    Map.of("baselineWatermark", batch.getSourceWatermark(), "currentWatermark", currentWatermark));
        }

        String actorName = actor == null ? "system" : actor.getUsername();
        long nextRevision = accessRevisionService.bumpAccessRevision(actorName);
        Instant now = Instant.now();
        batch.setStatus(ObsAccessMigration.STATUS_COMPLETED);
        batch.setCompletedAt(now);
        migrationRepository.saveAndFlush(batch);

        auditService.record(actor, "ACCESS_MIGRATION_CUTOVER", "ACCESS_MIGRATION",
                batchId, "SUCCESS", Map.of("batchId", batchId, "accessRevision", nextRevision), null);

        return new CutoverReport(batchId, batch.getStatus(), nextRevision, now);
    }

    @Transactional(readOnly = true)
    public ObsAccessMigration getBatch(String batchId) {
        return requireBatch(batchId);
    }

    private ObsAccessMigration requireBatch(String batchId) {
        if (batchId == null || batchId.isBlank()) {
            throw SecurityAdminException.badRequest("BATCH_ID_REQUIRED");
        }
        return migrationRepository.findById(batchId.trim())
                .orElseThrow(() -> SecurityAdminException.notFound("MIGRATION_BATCH_NOT_FOUND"));
    }

    private String computeDigest(long watermark,
                                 Set<UserPairKey> pairs,
                                 Map<Long, List<String>> rollupByUser) {
        StringBuilder sb = new StringBuilder();
        sb.append("w=").append(watermark).append(';');
        for (UserPairKey p : pairs) {
            sb.append(p.userId()).append('|').append(p.permissionCode()).append('|').append(p.systemKey()).append('\n');
        }
        sb.append("rollup=").append(toJson(rollupByUser));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
