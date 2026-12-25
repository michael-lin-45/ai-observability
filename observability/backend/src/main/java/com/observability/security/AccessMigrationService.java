package com.observability.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Staged migration engine from legacy obs_user_system_scope to paired obs_user_scope_pair (Topic 87 §3.2, R2).
 * Enforces:
 * 1. Complete frozen baseline snapshot (all users + enabled status + ordered (p, s) pairs + default rollup sets).
 * 2. Strict stage progression (BASELINE_CAPTURED -> EXPANDED -> SHADOW_PASSED -> COMPLETED).
 * 3. Strict post-cutover shadow diff (with LEGACY_UNMIGRATED fallback disabled) against the frozen baseline.
 * 4. Atomic re-verification of watermark, rollup revision, and zero-diff inside the cutover transaction.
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
    private AccessDelegationGuard delegationGuard;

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

    @Autowired(required = false)
    void setDelegationGuard(AccessDelegationGuard delegationGuard) {
        this.delegationGuard = delegationGuard;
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

    public record AbandonReport(
            String batchId,
            int discardedStagedCount,
            String status) {
    }

    private record FrozenBaseline(
            long sourceWatermark,
            long rollupRevision,
            boolean expanded,
            Map<Long, Boolean> userStates,
            TreeSet<UserPairKey> pairs,
            TreeSet<UserPairKey> legacyUnmigratedPairs,
            Map<Long, List<String>> rollupByUser) {
    }

    private record ComputedDiff(
            List<ShadowDiffEntry> addedDetails,
            List<ShadowDiffEntry> lostDetails) {
        boolean passed() {
            return addedDetails.isEmpty() && lostDetails.isEmpty();
        }
    }

    @Transactional
    public BaselineReport captureBaseline(CurrentUserPrincipal actor) {
        requireMigrationOperator(actor, null);
        long watermark = accessRevisionService.currentAccessRevision();
        long rollupRevision = accessRevisionService.currentRollupRevision();
        List<AuthUser> allUsers = userRepository.findAll().stream()
                .sorted(Comparator.comparing(AuthUser::getId))
                .toList();

        Map<Long, Boolean> userStates = new TreeMap<>();
        TreeSet<UserPairKey> baselinePairs = new TreeSet<>();
        TreeSet<UserPairKey> legacyUnmigratedPairs = new TreeSet<>();
        Map<Long, List<String>> rollupByUser = new TreeMap<>();
        for (AuthUser user : allUsers) {
            userStates.put(user.getId(), user.isEnabled());
            PairedAccessService.EffectiveAccessResolution preCutover = pairedAccessService.resolveEntity(user, true);
            TreeSet<String> userSystems = new TreeSet<>();
            for (Map.Entry<PairedAccessService.AccessPair, List<PairedAccessService.AccessSource>> entry
                    : preCutover.pairSources().entrySet()) {
                PairedAccessService.AccessPair pair = entry.getKey();
                UserPairKey key = new UserPairKey(user.getId(), pair.permissionCode(), pair.systemKey());
                baselinePairs.add(key);
                userSystems.add(pair.systemKey());
                boolean fromLegacyUnmigrated = entry.getValue().stream()
                        .anyMatch(s -> PairedAccessService.SOURCE_LEGACY_UNMIGRATED.equals(s.sourceKind()));
                if (fromLegacyUnmigrated) {
                    legacyUnmigratedPairs.add(key);
                }
            }
            List<String> rollup = userSystems.stream()
                    .filter(s -> settingsService == null || settingsService.isIncludedInAll(s))
                    .toList();
            rollupByUser.put(user.getId(), rollup);
        }

        String digest = computeDigest(watermark, rollupRevision, userStates, baselinePairs, rollupByUser);
        String batchId = "mig-" + UUID.randomUUID();
        Instant now = Instant.now();

        FrozenBaseline frozen = new FrozenBaseline(
                watermark, rollupRevision, false, userStates, baselinePairs, legacyUnmigratedPairs, rollupByUser);

        migrationRepository.saveAndFlush(ObsAccessMigration.builder()
                .batchId(batchId)
                .status(ObsAccessMigration.STATUS_BASELINE_CAPTURED)
                .sourceWatermark(watermark)
                .baselineDigest(digest)
                .addedCount(0)
                .lostCount(0)
                .detailJson(serializeBatchState(frozen, List.of(), List.of()))
                .startedAt(now)
                .build());

        auditService.record(actor, "ACCESS_MIGRATION_BASELINE", "ACCESS_MIGRATION",
                batchId, "SUCCESS", Map.of("batchId", batchId, "accessRevision", watermark), null);

        return new BaselineReport(batchId, watermark, digest, allUsers.size(),
                baselinePairs.size(), ObsAccessMigration.STATUS_BASELINE_CAPTURED);
    }

    /**
     * Stages LEGACY_COMPAT candidate rows strictly as {@code STATUS_STAGED} scoped to {@code batchId}.
     * Live authorization never reads STAGED rows; expansion only covers pairs that were genuinely
     * effective via {@code LEGACY_UNMIGRATED} in the frozen baseline (R2 staging isolation).
     */
    @Transactional
    public ExpandReport expandLegacyPairs(CurrentUserPrincipal actor, String batchId) {
        requireMigrationOperator(actor, batchId);
        ObsAccessMigration batch = lockBatch(batchId);
        assertBatchMutable(batch);
        FrozenBaseline frozen = deserializeBaseline(batch);
        verifyWatermarks(batch, frozen);

        List<AuthUser> allUsers = userRepository.findAll().stream()
                .sorted(Comparator.comparing(AuthUser::getId))
                .toList();
        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();
        String sourcePrefix = PairedAccessService.migrationSourcePrefix(batchId);

        int inserted = 0;
        int skipped = 0;
        for (AuthUser user : allUsers) {
            if (user.getId() == null || !user.isEnabled()) {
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
                String sourceId = sourcePrefix + "legacy:" + legacy.getId();
                for (AuthRole role : user.getRoles()) {
                    if (role == null || role.getId() == null || role.getPermissions() == null) {
                        continue;
                    }
                    for (AuthPermission perm : role.getPermissions()) {
                        if (perm == null || perm.getCode() == null) {
                            continue;
                        }
                        // Never expand dormant legacy rows that were NOT effective via LEGACY_UNMIGRATED in baseline.
                        UserPairKey candidateKey = new UserPairKey(user.getId(), perm.getCode(), systemKey);
                        if (!frozen.legacyUnmigratedPairs().contains(candidateKey)) {
                            continue;
                        }
                        var existingOpt = userScopePairRepository
                                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                                        user.getId(), systemKey, perm.getCode(),
                                        ObsUserScopePair.SOURCE_LEGACY_COMPAT, sourceId, role.getId());
                        if (existingOpt.isPresent()) {
                            ObsUserScopePair existing = existingOpt.get();
                            if (ObsUserScopePair.STATUS_STAGED.equals(existing.getStatus())
                                    || ObsUserScopePair.STATUS_ACTIVE.equals(existing.getStatus())) {
                                skipped++;
                                continue;
                            }
                            existing.setStatus(ObsUserScopePair.STATUS_STAGED);
                            existing.setGrantedBy(actorName);
                            existing.setRevokedAt(null);
                            existing.setRevokedRevision(null);
                            userScopePairRepository.save(existing);
                            inserted++;
                            continue;
                        }
                        userScopePairRepository.save(ObsUserScopePair.builder()
                                .userId(user.getId())
                                .systemKey(systemKey)
                                .permissionCode(perm.getCode())
                                .sourceKind(ObsUserScopePair.SOURCE_LEGACY_COMPAT)
                                .sourceId(sourceId)
                                .sourceRoleId(role.getId())
                                .status(ObsUserScopePair.STATUS_STAGED)
                                .grantedBy(actorName)
                                .createdAt(now)
                                .build());
                        inserted++;
                    }
                }
            }
        }
        userScopePairRepository.flush();

        FrozenBaseline expandedBaseline = new FrozenBaseline(
                frozen.sourceWatermark(), frozen.rollupRevision(), true,
                frozen.userStates(), frozen.pairs(), frozen.legacyUnmigratedPairs(), frozen.rollupByUser());
        batch.setStatus(ObsAccessMigration.STATUS_EXPANDED);
        batch.setDetailJson(serializeBatchState(expandedBaseline, List.of(), List.of()));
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
        requireMigrationOperator(actor, batchId);
        ObsAccessMigration batch = lockBatch(batchId);
        assertBatchMutable(batch);
        FrozenBaseline frozen = deserializeBaseline(batch);
        if (!frozen.expanded() || ObsAccessMigration.STATUS_BASELINE_CAPTURED.equals(batch.getStatus())) {
            throw SecurityAdminException.conflict("MIGRATION_EXPANSION_REQUIRED",
                    Map.of("batchId", batchId, "status", batch.getStatus()));
        }
        long currentWatermark = verifyWatermarks(batch, frozen);

        ComputedDiff diff = computeStrictPostCutoverDiff(batchId, frozen, injectedAdded, injectedLost);
        boolean passed = diff.passed();
        batch.setAddedCount(diff.addedDetails().size());
        batch.setLostCount(diff.lostDetails().size());
        batch.setStatus(passed ? ObsAccessMigration.STATUS_SHADOW_PASSED : ObsAccessMigration.STATUS_SHADOW_FAILED);
        batch.setDetailJson(serializeBatchState(frozen, diff.addedDetails(), diff.lostDetails()));
        migrationRepository.saveAndFlush(batch);

        auditService.record(actor, "ACCESS_MIGRATION_SHADOW_DIFF", "ACCESS_MIGRATION",
                batchId, passed ? "SUCCESS" : "FAILURE",
                Map.of("batchId", batchId,
                        "addedCount", diff.addedDetails().size(),
                        "lostCount", diff.lostDetails().size()), null);

        return new ShadowDiffReport(
                batchId,
                batch.getSourceWatermark(),
                currentWatermark,
                passed,
                diff.addedDetails().size(),
                diff.lostDetails().size(),
                List.copyOf(diff.addedDetails()),
                List.copyOf(diff.lostDetails()),
                batch.getStatus());
    }

    @Transactional
    public CutoverReport cutover(CurrentUserPrincipal actor, String batchId) {
        requireMigrationOperator(actor, batchId);
        ObsAccessMigration batch = lockBatch(batchId);
        assertBatchMutable(batch);
        FrozenBaseline frozen = deserializeBaseline(batch);
        if (!frozen.expanded()) {
            throw SecurityAdminException.conflict("MIGRATION_EXPANSION_REQUIRED",
                    Map.of("batchId", batchId, "status", batch.getStatus()));
        }
        if (!ObsAccessMigration.STATUS_SHADOW_PASSED.equals(batch.getStatus())
                || batch.getAddedCount() != 0 || batch.getLostCount() != 0) {
            throw SecurityAdminException.conflict("MIGRATION_SHADOW_DIFF_NOT_PASSED",
                    Map.of("addedCount", batch.getAddedCount(), "lostCount", batch.getLostCount(),
                            "status", batch.getStatus()));
        }
        verifyWatermarks(batch, frozen);

        // Re-verify strict post-cutover zero-diff atomically inside the cutover transaction (R2).
        ComputedDiff liveDiff = computeStrictPostCutoverDiff(batchId, frozen, null, null);
        if (!liveDiff.passed()) {
            throw SecurityAdminException.conflict("MIGRATION_SHADOW_DIFF_NOT_PASSED",
                    Map.of("addedCount", liveDiff.addedDetails().size(),
                            "lostCount", liveDiff.lostDetails().size(),
                            "status", ObsAccessMigration.STATUS_SHADOW_FAILED));
        }

        Instant now = Instant.now();
        String actorName = actor == null ? "system" : actor.getUsername();
        String sourcePrefix = PairedAccessService.migrationSourcePrefix(batchId);

        // Atomically promote ONLY this batch's STAGED rows to ACTIVE.
        List<ObsUserScopePair> batchStaged = userScopePairRepository
                .findByStatusAndSourceIdStartingWith(ObsUserScopePair.STATUS_STAGED, sourcePrefix);
        for (ObsUserScopePair pair : batchStaged) {
            pair.setStatus(ObsUserScopePair.STATUS_ACTIVE);
            userScopePairRepository.save(pair);
        }
        userScopePairRepository.flush();

        long nextRevision = accessRevisionService.bumpAccessRevision(actorName);

        // Discard any leftover STAGED rows from abandoned/interleaved batches as DISCARDED (never REVOKED),
        // keeping uncommitted candidates distinct from formally revoked live grants (Round 4 A).
        List<ObsUserScopePair> otherStaged = userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_STAGED);
        for (ObsUserScopePair stale : otherStaged) {
            stale.setStatus(ObsUserScopePair.STATUS_DISCARDED);
            stale.setRevokedAt(now);
            stale.setRevokedRevision(nextRevision);
            userScopePairRepository.save(stale);
        }
        userScopePairRepository.flush();

        batch.setStatus(ObsAccessMigration.STATUS_COMPLETED);
        batch.setCompletedAt(now);
        migrationRepository.saveAndFlush(batch);

        auditService.record(actor, "ACCESS_MIGRATION_CUTOVER", "ACCESS_MIGRATION",
                batchId, "SUCCESS", Map.of("batchId", batchId, "accessRevision", nextRevision), null);

        return new CutoverReport(batchId, batch.getStatus(), nextRevision, now);
    }

    /**
     * Cleanly discards a non-completed batch and its STAGED candidate rows as {@code STATUS_DISCARDED}
     * (never {@code STATUS_REVOKED}) so live legacy authorization is completely unaffected (Round 4 A).
     */
    @Transactional
    public AbandonReport abandonBatch(CurrentUserPrincipal actor, String batchId) {
        requireMigrationOperator(actor, batchId);
        ObsAccessMigration batch = lockBatch(batchId);
        if (ObsAccessMigration.STATUS_COMPLETED.equals(batch.getStatus())) {
            throw SecurityAdminException.conflict("MIGRATION_ALREADY_COMPLETED");
        }
        Instant now = Instant.now();
        String sourcePrefix = PairedAccessService.migrationSourcePrefix(batchId);
        List<ObsUserScopePair> staged = userScopePairRepository
                .findByStatusAndSourceIdStartingWith(ObsUserScopePair.STATUS_STAGED, sourcePrefix);
        for (ObsUserScopePair row : staged) {
            row.setStatus(ObsUserScopePair.STATUS_DISCARDED);
            row.setRevokedAt(now);
            userScopePairRepository.save(row);
        }
        userScopePairRepository.flush();
        batch.setStatus(ObsAccessMigration.STATUS_ABANDONED);
        migrationRepository.saveAndFlush(batch);

        auditService.record(actor, "ACCESS_MIGRATION_ABANDONED", "ACCESS_MIGRATION",
                batchId, "SUCCESS", Map.of("batchId", batchId), null);
        return new AbandonReport(batchId, staged.size(), batch.getStatus());
    }

    /**
     * Operator-scoped migration status query (Round 4 E): strictly requires live DB SUPER_ADMIN
     * BEFORE looking up batchId so scoped role readers can neither inspect global baselines nor probe batch IDs.
     */
    @Transactional(readOnly = true)
    public ObsAccessMigration getBatch(CurrentUserPrincipal actor, String batchId) {
        if (actor == null) {
            throw SecurityAdminException.forbidden("SUPER_ADMIN_REQUIRED");
        }
        requireMigrationOperator(actor, null);
        return requireBatch(batchId);
    }

    /** Internal unscoped lookup (never bound to HTTP endpoints). */
    @Transactional(readOnly = true)
    public ObsAccessMigration getBatch(String batchId) {
        return requireBatch(batchId);
    }

    private void requireMigrationOperator(CurrentUserPrincipal actor, String batchId) {
        if (actor != null && delegationGuard != null) {
            delegationGuard.assertSuperAdmin(actor, "ACCESS_MIGRATION", batchId, null);
        }
    }

    private void assertBatchMutable(ObsAccessMigration batch) {
        if (ObsAccessMigration.STATUS_COMPLETED.equals(batch.getStatus())) {
            throw SecurityAdminException.conflict("MIGRATION_ALREADY_COMPLETED");
        }
        if (ObsAccessMigration.STATUS_ABANDONED.equals(batch.getStatus())) {
            throw SecurityAdminException.conflict("MIGRATION_BATCH_ABANDONED");
        }
    }

    private ObsAccessMigration lockBatch(String batchId) {
        if (batchId == null || batchId.isBlank()) {
            throw SecurityAdminException.badRequest("BATCH_ID_REQUIRED");
        }
        return migrationRepository.findByIdForUpdate(batchId.trim())
                .orElseThrow(() -> SecurityAdminException.notFound("MIGRATION_BATCH_NOT_FOUND"));
    }

    private long verifyWatermarks(ObsAccessMigration batch, FrozenBaseline frozen) {
        long currentWatermark = accessRevisionService.currentAccessRevision();
        long currentRollup = accessRevisionService.currentRollupRevision();
        if (batch.getSourceWatermark() <= 0
                || currentWatermark != batch.getSourceWatermark()
                || currentRollup != frozen.rollupRevision()) {
            throw SecurityAdminException.conflict("MIGRATION_WATERMARK_DRIFTED",
                    Map.of("baselineWatermark", batch.getSourceWatermark(),
                            "currentWatermark", currentWatermark,
                            "baselineRollupRevision", frozen.rollupRevision(),
                            "currentRollupRevision", currentRollup));
        }
        String expectedDigest = computeDigest(
                frozen.sourceWatermark(), frozen.rollupRevision(),
                frozen.userStates(), frozen.pairs(), frozen.rollupByUser());
        if (batch.getBaselineDigest() != null && !Objects.equals(batch.getBaselineDigest(), expectedDigest)) {
            throw SecurityAdminException.conflict("MIGRATION_BASELINE_CORRUPTED");
        }
        return currentWatermark;
    }

    private ComputedDiff computeStrictPostCutoverDiff(String batchId,
                                                      FrozenBaseline frozen,
                                                      List<ShadowDiffEntry> injectedAdded,
                                                      List<ShadowDiffEntry> injectedLost) {
        List<AuthUser> allUsers = userRepository.findAll().stream()
                .sorted(Comparator.comparing(AuthUser::getId))
                .toList();

        Map<Long, Boolean> currentUserStates = new TreeMap<>();
        TreeSet<UserPairKey> candidatePairs = new TreeSet<>();
        Map<UserPairKey, String> candidateSourceSummary = new LinkedHashMap<>();
        Map<Long, List<String>> candidateRollupByUser = new TreeMap<>();

        for (AuthUser user : allUsers) {
            currentUserStates.put(user.getId(), user.isEnabled());
            // Evaluate strict post-cutover candidate: Step 3 disabled, ACTIVE + ONLY this batch's STAGED rows.
            PairedAccessService.EffectiveAccessResolution resolution =
                    pairedAccessService.resolveEntityForMigrationBatch(user, batchId);
            TreeSet<String> userSystems = new TreeSet<>();
            for (Map.Entry<PairedAccessService.AccessPair, List<PairedAccessService.AccessSource>> entry
                    : resolution.pairSources().entrySet()) {
                UserPairKey key = new UserPairKey(user.getId(), entry.getKey().permissionCode(), entry.getKey().systemKey());
                candidatePairs.add(key);
                userSystems.add(entry.getKey().systemKey());
                String srcKind = entry.getValue().isEmpty() ? "PAIRED" : entry.getValue().get(0).sourceKind();
                candidateSourceSummary.put(key, srcKind);
            }
            List<String> rollup = userSystems.stream()
                    .filter(s -> settingsService == null || settingsService.isIncludedInAll(s))
                    .toList();
            candidateRollupByUser.put(user.getId(), rollup);
        }

        List<ShadowDiffEntry> addedDetails = new ArrayList<>();
        List<ShadowDiffEntry> lostDetails = new ArrayList<>();

        // 1. User roster & enabled-state completeness check
        for (Map.Entry<Long, Boolean> entry : frozen.userStates().entrySet()) {
            Long uid = entry.getKey();
            Boolean baselineEnabled = entry.getValue();
            if (!currentUserStates.containsKey(uid)) {
                lostDetails.add(new ShadowDiffEntry(uid, "*", "*", "USER_MISSING"));
            } else if (!Objects.equals(baselineEnabled, currentUserStates.get(uid))) {
                lostDetails.add(new ShadowDiffEntry(uid, "*", "*", "USER_STATUS_DRIFT"));
            }
        }
        for (Long uid : currentUserStates.keySet()) {
            if (!frozen.userStates().containsKey(uid)) {
                addedDetails.add(new ShadowDiffEntry(uid, "*", "*", "USER_ADDED"));
            }
        }

        // 2. Exact ordered (userId, permissionCode, systemKey) pair comparison
        for (UserPairKey key : candidatePairs) {
            if (!frozen.pairs().contains(key)) {
                addedDetails.add(new ShadowDiffEntry(key.userId(), key.permissionCode(), key.systemKey(),
                        candidateSourceSummary.getOrDefault(key, "PAIRED")));
            }
        }
        for (UserPairKey key : frozen.pairs()) {
            if (!candidatePairs.contains(key)) {
                lostDetails.add(new ShadowDiffEntry(key.userId(), key.permissionCode(), key.systemKey(),
                        "MISSING_POST_CUTOVER_PAIR"));
            }
        }

        // 3. Per-user default rollup scope comparison
        for (Map.Entry<Long, List<String>> entry : frozen.rollupByUser().entrySet()) {
            Long uid = entry.getKey();
            Set<String> expectedRollup = new TreeSet<>(entry.getValue());
            Set<String> actualRollup = new TreeSet<>(candidateRollupByUser.getOrDefault(uid, List.of()));
            for (String s : actualRollup) {
                if (!expectedRollup.contains(s)) {
                    addedDetails.add(new ShadowDiffEntry(uid, "ROLLUP_DEFAULT", s, "ROLLUP_SCOPE_ADDED"));
                }
            }
            for (String s : expectedRollup) {
                if (!actualRollup.contains(s)) {
                    lostDetails.add(new ShadowDiffEntry(uid, "ROLLUP_DEFAULT", s, "ROLLUP_SCOPE_LOST"));
                }
            }
        }

        // Fault injection support for A01 verification.
        if (injectedAdded != null) {
            addedDetails.addAll(injectedAdded);
        }
        if (injectedLost != null) {
            lostDetails.addAll(injectedLost);
        }

        return new ComputedDiff(addedDetails, lostDetails);
    }

    private ObsAccessMigration requireBatch(String batchId) {
        if (batchId == null || batchId.isBlank()) {
            throw SecurityAdminException.badRequest("BATCH_ID_REQUIRED");
        }
        return migrationRepository.findById(batchId.trim())
                .orElseThrow(() -> SecurityAdminException.notFound("MIGRATION_BATCH_NOT_FOUND"));
    }

    private String serializeBatchState(FrozenBaseline baseline,
                                       List<ShadowDiffEntry> addedDetails,
                                       List<ShadowDiffEntry> lostDetails) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("sourceWatermark", baseline.sourceWatermark());
        root.put("rollupRevision", baseline.rollupRevision());
        root.put("expanded", baseline.expanded());
        root.put("userCount", baseline.userStates().size());
        root.put("totalPairs", baseline.pairs().size());

        Map<String, Boolean> userStatesStr = new LinkedHashMap<>();
        baseline.userStates().forEach((k, v) -> userStatesStr.put(String.valueOf(k), v));
        root.put("userStates", userStatesStr);

        List<Map<String, Object>> pairRows = new ArrayList<>(baseline.pairs().size());
        for (UserPairKey p : baseline.pairs()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("userId", p.userId());
            row.put("permissionCode", p.permissionCode());
            row.put("systemKey", p.systemKey());
            pairRows.add(row);
        }
        root.put("baselinePairs", pairRows);

        List<Map<String, Object>> legacyPairRows = new ArrayList<>(baseline.legacyUnmigratedPairs().size());
        for (UserPairKey p : baseline.legacyUnmigratedPairs()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("userId", p.userId());
            row.put("permissionCode", p.permissionCode());
            row.put("systemKey", p.systemKey());
            legacyPairRows.add(row);
        }
        root.put("legacyUnmigratedPairs", legacyPairRows);

        Map<String, List<String>> rollupStr = new LinkedHashMap<>();
        baseline.rollupByUser().forEach((k, v) -> rollupStr.put(String.valueOf(k), v));
        root.put("rollupByUser", rollupStr);

        root.put("addedDetails", addedDetails == null ? List.of() : addedDetails);
        root.put("lostDetails", lostDetails == null ? List.of() : lostDetails);
        return toJson(root);
    }

    private FrozenBaseline deserializeBaseline(ObsAccessMigration batch) {
        if (batch.getDetailJson() == null || batch.getDetailJson().isBlank()) {
            throw SecurityAdminException.conflict("MIGRATION_BASELINE_CORRUPTED");
        }
        try {
            JsonNode root = objectMapper.readTree(batch.getDetailJson());
            long watermark = root.path("sourceWatermark").asLong(batch.getSourceWatermark());
            long rollupRevision = root.path("rollupRevision").asLong(1L);
            boolean expanded = root.path("expanded").asBoolean(false);

            Map<Long, Boolean> userStates = new TreeMap<>();
            JsonNode statesNode = root.path("userStates");
            if (statesNode.isObject()) {
                var fields = statesNode.fields();
                while (fields.hasNext()) {
                    var entry = fields.next();
                    userStates.put(Long.parseLong(entry.getKey()), entry.getValue().asBoolean());
                }
            }

            TreeSet<UserPairKey> pairs = new TreeSet<>();
            JsonNode pairsNode = root.path("baselinePairs");
            if (pairsNode.isArray()) {
                for (JsonNode row : pairsNode) {
                    pairs.add(new UserPairKey(
                            row.path("userId").asLong(),
                            row.path("permissionCode").asText(),
                            row.path("systemKey").asText()));
                }
            }

            TreeSet<UserPairKey> legacyPairs = new TreeSet<>();
            JsonNode legacyNode = root.path("legacyUnmigratedPairs");
            if (legacyNode.isArray()) {
                for (JsonNode row : legacyNode) {
                    legacyPairs.add(new UserPairKey(
                            row.path("userId").asLong(),
                            row.path("permissionCode").asText(),
                            row.path("systemKey").asText()));
                }
            }

            Map<Long, List<String>> rollupByUser = new TreeMap<>();
            JsonNode rollupNode = root.path("rollupByUser");
            if (rollupNode.isObject()) {
                var fields = rollupNode.fields();
                while (fields.hasNext()) {
                    var entry = fields.next();
                    List<String> keys = new ArrayList<>();
                    if (entry.getValue().isArray()) {
                        for (JsonNode item : entry.getValue()) {
                            keys.add(item.asText());
                        }
                    }
                    rollupByUser.put(Long.parseLong(entry.getKey()), List.copyOf(keys));
                }
            }
            return new FrozenBaseline(watermark, rollupRevision, expanded, userStates, pairs, legacyPairs, rollupByUser);
        } catch (Exception ex) {
            throw SecurityAdminException.conflict("MIGRATION_BASELINE_CORRUPTED");
        }
    }

    private String computeDigest(long watermark,
                                 long rollupRevision,
                                 Map<Long, Boolean> userStates,
                                 Set<UserPairKey> pairs,
                                 Map<Long, List<String>> rollupByUser) {
        StringBuilder sb = new StringBuilder();
        sb.append("w=").append(watermark).append(";r=").append(rollupRevision).append(';');
        for (Map.Entry<Long, Boolean> entry : userStates.entrySet()) {
            sb.append("u=").append(entry.getKey()).append(':').append(entry.getValue()).append(';');
        }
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
