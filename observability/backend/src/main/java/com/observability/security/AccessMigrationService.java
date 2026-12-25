package com.observability.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessHistoricalAdjudication;
import com.observability.model.ObsAccessMigration;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.model.SecurityAuditEvent;
import com.observability.repository.AccessHistoricalAdjudicationRepository;
import com.observability.repository.AccessMigrationRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.SecurityAuditEventRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import com.observability.security.dto.HistoricalAdjudicationResolveRequest;
import com.observability.service.SettingsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
    private SecurityAuditEventRepository auditEventRepository;
    private AccessHistoricalAdjudicationRepository adjudicationRepository;
    private SecuritySessionService sessionService;
    private TransactionTemplate requiresNewTx;

    public static final String CLASS_PROVABLY_NATIVE_USER_DIRECT = "PROVABLY_NATIVE_USER_DIRECT";
    public static final String CLASS_PROVABLY_LEGACY_API_ORIGIN = "PROVABLY_LEGACY_API_ORIGIN";
    public static final String CLASS_AMBIGUOUS_MANUAL_REVIEW_REQUIRED = "AMBIGUOUS_MANUAL_REVIEW_REQUIRED";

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

    @Autowired(required = false)
    void setAuditEventRepository(SecurityAuditEventRepository auditEventRepository) {
        this.auditEventRepository = auditEventRepository;
    }

    @Autowired(required = false)
    void setAdjudicationRepository(AccessHistoricalAdjudicationRepository adjudicationRepository) {
        this.adjudicationRepository = adjudicationRepository;
    }

    @Autowired(required = false)
    void setSessionService(SecuritySessionService sessionService) {
        this.sessionService = sessionService;
    }

    @Autowired(required = false)
    void setTransactionManager(PlatformTransactionManager transactionManager) {
        if (transactionManager != null) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTx = template;
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void onApplicationReady() {
        upgradeDuplicateSourceIds();
    }

    /**
     * Idempotent upgrade routine (Topic 87 Round 8, Pillar B):
     * Detects any groups in obs_user_scope_pair sharing (userId, systemKey, permissionCode, sourceKind, sourceId)
     * with count > 1 (e.g. legacy pre-Round-8 multi-role expansions) and deterministically assigns unique
     * bounded sourceIds without altering effective permissions.
     */
    @Transactional
    public int upgradeDuplicateSourceIds() {
        if (userScopePairRepository == null) {
            return 0;
        }
        List<ObsUserScopePair> allRows = userScopePairRepository.findAll().stream()
                .sorted(Comparator.comparing(ObsUserScopePair::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();
        if (allRows.size() < 2) {
            return 0;
        }
        Map<String, List<ObsUserScopePair>> groups = new LinkedHashMap<>();
        Set<String> occupied = new HashSet<>();
        for (ObsUserScopePair row : allRows) {
            String ns = row.getUserId() + "\0" + row.getSystemKey() + "\0"
                    + row.getPermissionCode() + "\0" + row.getSourceKind();
            String key = ns + "\0" + row.getSourceId();
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
            occupied.add(key);
        }
        int upgraded = 0;
        for (List<ObsUserScopePair> group : groups.values()) {
            if (group.size() <= 1) {
                continue;
            }
            for (ObsUserScopePair row : group) {
                String ns = row.getUserId() + "\0" + row.getSystemKey() + "\0"
                        + row.getPermissionCode() + "\0" + row.getSourceKind();
                String original = row.getSourceId();
                String candidate = ObsUserScopePair.boundSourceId(original + ":r" + row.getSourceRoleId());
                if (occupied.contains(ns + "\0" + candidate)) {
                    candidate = ObsUserScopePair.boundSourceId(
                            original + ":r" + row.getSourceRoleId() + ":p" + row.getId());
                }
                while (occupied.contains(ns + "\0" + candidate)) {
                    candidate = ObsUserScopePair.boundSourceId(
                            original + ":p" + row.getId() + ":" + UUID.randomUUID().toString().replace("-", "").substring(0, 6));
                }
                row.setSourceId(candidate);
                userScopePairRepository.save(row);
                occupied.add(ns + "\0" + candidate);
                upgraded++;
            }
        }
        if (upgraded > 0) {
            userScopePairRepository.flush();
        }
        return upgraded;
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

    public record HistoricalDirectClassification(
            Long pairId,
            Long userId,
            String permissionCode,
            String systemKey,
            String sourceId,
            String approvalRef,
            String classification,
            String reason,
            boolean hasLegacyScopeRow,
            int legacyApiGrantAuditCount,
            int pairedDirectGrantAuditCount,
            String adjudicationStatus,
            Long adjudicationVersion) {
    }

    public record HistoricalDirectAuditReport(
            int totalActiveUserDirectCount,
            int nativeCount,
            int legacyApiOriginCount,
            int ambiguousCount,
            boolean cutoverBlocked,
            List<HistoricalDirectClassification> entries) {
    }

    public record HistoricalAdjudicationResolveReport(
            Long pairId,
            String decision,
            String adjudicationStatus,
            String resolvedBy,
            Instant resolvedAt,
            long version,
            long accessRevision) {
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
        upgradeDuplicateSourceIds();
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
        upgradeDuplicateSourceIds();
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
                        // Globally unique, bounded sourceId per (legacyRow, role, permission) (Round 8 Pillar B).
                        String sourceId = ObsUserScopePair.boundSourceId(
                                sourcePrefix + "legacy:" + legacy.getId() + ":r" + role.getId() + ":" + perm.getCode());
                        var existingOpt = userScopePairRepository
                                .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
                                        user.getId(), systemKey, perm.getCode(),
                                        ObsUserScopePair.SOURCE_LEGACY_COMPAT, sourceId, role.getId());
                        if (existingOpt.isPresent()) {
                            ObsUserScopePair existing = existingOpt.get();
                            if (ObsUserScopePair.STATUS_STAGED.equals(existing.getStatus())
                                    || ObsUserScopePair.STATUS_ACTIVE.equals(existing.getStatus())
                                    || ObsUserScopePair.STATUS_REVOKED.equals(existing.getStatus())) {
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
        upgradeDuplicateSourceIds();
        ObsAccessMigration batch = lockBatch(batchId);
        assertBatchMutable(batch);
        FrozenBaseline frozen = deserializeBaseline(batch);
        if (!frozen.expanded() || ObsAccessMigration.STATUS_BASELINE_CAPTURED.equals(batch.getStatus())) {
            throw SecurityAdminException.conflict("MIGRATION_EXPANSION_REQUIRED",
                    Map.of("batchId", batchId, "status", batch.getStatus()));
        }
        long currentWatermark = verifyWatermarks(batch, frozen);
        enforceHistoricalDirectCutoverGate();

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
        upgradeDuplicateSourceIds();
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
        enforceHistoricalDirectCutoverGate();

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
        // keeping uncommitted candidates distinct from formally revoked live grants (Round 4 A),
        // and transition those superseded ObsAccessMigration batches to STATUS_ABANDONED (Round 7 Pillar 3).
        List<ObsUserScopePair> otherStaged = userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_STAGED);
        Set<String> supersededBatchIds = new TreeSet<>();
        for (ObsUserScopePair stale : otherStaged) {
            stale.setStatus(ObsUserScopePair.STATUS_DISCARDED);
            stale.setRevokedAt(now);
            stale.setRevokedRevision(nextRevision);
            userScopePairRepository.save(stale);
            String supersededId = extractBatchIdFromSourceId(stale.getSourceId());
            if (supersededId != null && !supersededId.equals(batchId)) {
                supersededBatchIds.add(supersededId);
            }
        }
        userScopePairRepository.flush();

        for (String supersededId : supersededBatchIds) {
            migrationRepository.findByIdForUpdate(supersededId).ifPresent(otherBatch -> {
                if (!ObsAccessMigration.STATUS_COMPLETED.equals(otherBatch.getStatus())
                        && !ObsAccessMigration.STATUS_ABANDONED.equals(otherBatch.getStatus())) {
                    otherBatch.setStatus(ObsAccessMigration.STATUS_ABANDONED);
                    migrationRepository.save(otherBatch);
                }
            });
        }
        if (!supersededBatchIds.isEmpty()) {
            migrationRepository.flush();
        }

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
     * Persistent classification of historical mixed USER_DIRECT records (Round 7 Pillar 3, Round 8 Pillar D).
     * Strictly requires live DB SUPER_ADMIN. Newly discovered mixed/ambiguous records are durably persisted
     * as OPEN adjudications; existing OPEN adjudications are NEVER auto-cleared across re-scans, grants,
     * revokes, approvalRef edits, or restarts.
     */
    @Transactional
    public HistoricalDirectAuditReport auditHistoricalMixedDirectRecords(CurrentUserPrincipal actor) {
        if (actor == null) {
            throw SecurityAdminException.forbidden("SUPER_ADMIN_REQUIRED");
        }
        requireMigrationOperator(actor, null);
        return classifyHistoricalMixedDirectRecords();
    }

    /**
     * Controlled SUPER_ADMIN resolution of a persisted historical mixed-direct adjudication (Round 8 Pillar D).
     */
    @Transactional
    public HistoricalAdjudicationResolveReport resolveHistoricalAdjudication(
            CurrentUserPrincipal actor,
            Long pairId,
            HistoricalAdjudicationResolveRequest request,
            HttpServletRequest httpRequest) {
        if (actor == null) {
            throw SecurityAdminException.forbidden("SUPER_ADMIN_REQUIRED");
        }
        requireMigrationOperator(actor, null);
        if (adjudicationRepository == null) {
            throw SecurityAdminException.conflict("ADJUDICATION_REPOSITORY_UNAVAILABLE");
        }
        if (pairId == null || request == null) {
            throw SecurityAdminException.badRequest("ADJUDICATION_REQUEST_REQUIRED");
        }
        String decision = request.decision() == null ? "" : request.decision().trim().toUpperCase(Locale.ROOT);
        if (!ObsAccessHistoricalAdjudication.DECISION_CONFIRM_NATIVE_DIRECT.equals(decision)
                && !ObsAccessHistoricalAdjudication.DECISION_RECLASSIFY_TO_LEGACY_API_DIRECT.equals(decision)
                && !ObsAccessHistoricalAdjudication.DECISION_RETIRE_PAIR.equals(decision)) {
            throw SecurityAdminException.badRequest("ADJUDICATION_DECISION_INVALID");
        }
        if (request.reason() == null || request.reason().isBlank()) {
            throw SecurityAdminException.badRequest("ADJUDICATION_REASON_REQUIRED");
        }
        String reason = request.reason().trim();
        if (reason.length() > 256) {
            reason = reason.substring(0, 256);
        }
        if (request.expectedVersion() == null) {
            throw SecurityAdminException.badRequest("EXPECTED_VERSION_REQUIRED");
        }

        ObsAccessHistoricalAdjudication adj = adjudicationRepository.findByPairIdForUpdate(pairId)
                .orElseThrow(() -> SecurityAdminException.notFound("HISTORICAL_ADJUDICATION_NOT_FOUND"));
        if (adj.getVersion() != request.expectedVersion()) {
            throw SecurityAdminException.conflict("SECURITY_VERSION_CONFLICT",
                    Map.of("expectedVersion", adj.getVersion(), "providedVersion", request.expectedVersion()));
        }
        if (!ObsAccessHistoricalAdjudication.STATUS_OPEN.equals(adj.getStatus())) {
            throw SecurityAdminException.conflict("HISTORICAL_ADJUDICATION_ALREADY_RESOLVED",
                    Map.of("status", adj.getStatus()));
        }

        Instant now = Instant.now();
        String actorName = actor.getUsername() == null || actor.getUsername().isBlank()
                ? "system" : actor.getUsername().trim();
        long nextRevision = accessRevisionService.bumpAccessRevision(actorName);

        boolean invalidateUser = false;
        switch (decision) {
            case ObsAccessHistoricalAdjudication.DECISION_CONFIRM_NATIVE_DIRECT ->
                    adj.setStatus(ObsAccessHistoricalAdjudication.STATUS_RESOLVED_NATIVE_DIRECT);
            case ObsAccessHistoricalAdjudication.DECISION_RECLASSIFY_TO_LEGACY_API_DIRECT -> {
                ObsUserScopePair oldPair = userScopePairRepository.findById(pairId).orElse(null);
                if (oldPair != null && ObsUserScopePair.STATUS_ACTIVE.equals(oldPair.getStatus())) {
                    oldPair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                    oldPair.setRevokedAt(now);
                    oldPair.setRevokedRevision(nextRevision);
                    userScopePairRepository.save(oldPair);
                }
                List<ObsUserScopePair> existingLegacyApi = userScopePairRepository
                        .findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndStatus(
                                adj.getUserId(), adj.getSystemKey(), adj.getPermissionCode(),
                                ObsUserScopePair.SOURCE_LEGACY_API_DIRECT, ObsUserScopePair.STATUS_ACTIVE);
                if (existingLegacyApi.isEmpty()) {
                    String newSourceId = ObsUserScopePair.buildInstanceSourceId(
                            "legacy-api", adj.getUserId(), adj.getPermissionCode(), adj.getSystemKey());
                    userScopePairRepository.save(ObsUserScopePair.builder()
                            .userId(adj.getUserId())
                            .systemKey(adj.getSystemKey())
                            .permissionCode(adj.getPermissionCode())
                            .sourceKind(ObsUserScopePair.SOURCE_LEGACY_API_DIRECT)
                            .sourceId(newSourceId)
                            .sourceRoleId(0L)
                            .status(ObsUserScopePair.STATUS_ACTIVE)
                            .grantedBy(actorName)
                            .approvalRef(null)
                            .createdAt(now)
                            .build());
                }
                userScopePairRepository.flush();
                adj.setStatus(ObsAccessHistoricalAdjudication.STATUS_RESOLVED_RECLASSIFIED_LEGACY_API);
                invalidateUser = true;
            }
            case ObsAccessHistoricalAdjudication.DECISION_RETIRE_PAIR -> {
                ObsUserScopePair oldPair = userScopePairRepository.findById(pairId).orElse(null);
                if (oldPair != null && ObsUserScopePair.STATUS_ACTIVE.equals(oldPair.getStatus())) {
                    oldPair.setStatus(ObsUserScopePair.STATUS_REVOKED);
                    oldPair.setRevokedAt(now);
                    oldPair.setRevokedRevision(nextRevision);
                    userScopePairRepository.saveAndFlush(oldPair);
                }
                adj.setStatus(ObsAccessHistoricalAdjudication.STATUS_RESOLVED_RETIRED);
                invalidateUser = true;
            }
            default -> throw SecurityAdminException.badRequest("ADJUDICATION_DECISION_INVALID");
        }

        if (invalidateUser) {
            userRepository.findByIdForUpdate(adj.getUserId()).ifPresent(target -> {
                target.setAuthVersion(target.getAuthVersion() + 1);
                userRepository.saveAndFlush(target);
            });
            if (sessionService != null) {
                sessionService.invalidateUserAfterCommit(adj.getUserId());
            }
        }

        adj.setResolutionNote(reason);
        adj.setResolvedBy(actorName);
        adj.setResolvedAt(now);
        adj.setUpdatedAt(now);
        ObsAccessHistoricalAdjudication saved = adjudicationRepository.saveAndFlush(adj);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("pairId", pairId);
        details.put("targetUserId", saved.getUserId());
        details.put("permissionCode", saved.getPermissionCode());
        details.put("systemKey", saved.getSystemKey());
        details.put("decision", decision);
        details.put("adjudicationStatus", saved.getStatus());
        details.put("accessRevision", nextRevision);
        auditService.record(actor, "HISTORICAL_DIRECT_ADJUDICATED", "AUTH_USER",
                String.valueOf(saved.getUserId()), "SUCCESS", details, httpRequest);

        return new HistoricalAdjudicationResolveReport(
                saved.getPairId(),
                decision,
                saved.getStatus(),
                saved.getResolvedBy(),
                saved.getResolvedAt(),
                saved.getVersion(),
                nextRevision);
    }

    private void enforceHistoricalDirectCutoverGate() {
        HistoricalDirectAuditReport report = classifyHistoricalMixedDirectRecords();
        if (report.cutoverBlocked()) {
            List<Map<String, Object>> reviewEntries = report.entries().stream()
                    .filter(e -> !CLASS_PROVABLY_NATIVE_USER_DIRECT.equals(e.classification()))
                    .map(e -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("pairId", e.pairId());
                        m.put("userId", e.userId());
                        m.put("permissionCode", e.permissionCode());
                        m.put("systemKey", e.systemKey());
                        m.put("classification", e.classification());
                        m.put("reason", e.reason());
                        if (e.adjudicationStatus() != null) {
                            m.put("adjudicationStatus", e.adjudicationStatus());
                        }
                        if (e.adjudicationVersion() != null) {
                            m.put("adjudicationVersion", e.adjudicationVersion());
                        }
                        return m;
                    })
                    .toList();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("totalActiveUserDirectCount", report.totalActiveUserDirectCount());
            details.put("legacyApiOriginCount", report.legacyApiOriginCount());
            details.put("ambiguousCount", report.ambiguousCount());
            details.put("reviewEntries", reviewEntries);
            throw SecurityAdminException.conflict("HISTORICAL_MIXED_DIRECT_REVIEW_REQUIRED", details);
        }
    }

    private HistoricalDirectAuditReport classifyHistoricalMixedDirectRecords() {
        Map<Long, ObsAccessHistoricalAdjudication> existingAdjByPairId = new LinkedHashMap<>();
        if (adjudicationRepository != null) {
            for (ObsAccessHistoricalAdjudication adj : adjudicationRepository.findAll()) {
                existingAdjByPairId.put(adj.getPairId(), adj);
            }
        }

        List<ObsUserScopePair> allActive = userScopePairRepository.findByStatus(ObsUserScopePair.STATUS_ACTIVE);
        List<ObsUserScopePair> activeUserDirect = allActive.stream()
                .filter(p -> ObsUserScopePair.SOURCE_USER_DIRECT.equals(p.getSourceKind()))
                .sorted(Comparator.comparing(ObsUserScopePair::getUserId, Comparator.nullsLast(Long::compareTo))
                        .thenComparing(ObsUserScopePair::getSystemKey, Comparator.nullsLast(String::compareTo))
                        .thenComparing(ObsUserScopePair::getPermissionCode, Comparator.nullsLast(String::compareTo))
                        .thenComparing(ObsUserScopePair::getId, Comparator.nullsLast(Long::compareTo)))
                .toList();

        Set<String> anyLegacyApiDirectKeys = new TreeSet<>();
        Map<String, Instant> earliestLegacyApiDirectAtByTriple = new LinkedHashMap<>();
        for (ObsUserScopePair p : userScopePairRepository.findAll()) {
            if (ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(p.getSourceKind())) {
                String tripleKey = p.getUserId() + "|" + p.getPermissionCode() + "|" + p.getSystemKey();
                anyLegacyApiDirectKeys.add(tripleKey);
                if (p.getCreatedAt() != null) {
                    earliestLegacyApiDirectAtByTriple.merge(tripleKey, p.getCreatedAt(),
                            (a, b) -> a.isBefore(b) ? a : b);
                }
            }
        }

        Set<String> legacyScopeKeys = new TreeSet<>();
        for (ObsUserSystemScope row : userSystemScopeRepository.findAll()) {
            if (row.getUserId() == null || row.getSystemKey() == null
                    || SystemScopeBootstrap.SEEDED_MARKER.equals(row.getSystemKey())) {
                continue;
            }
            legacyScopeKeys.add(row.getUserId() + "|" + row.getSystemKey());
        }

        Map<String, Integer> systemGrantAuditCounts = new LinkedHashMap<>();
        Map<String, Instant> earliestSystemGrantAt = new LinkedHashMap<>();
        Map<String, Integer> pairedGrantAuditCounts = new LinkedHashMap<>();
        if (auditEventRepository != null) {
            Specification<SecurityAuditEvent> spec = (root, query, cb) -> cb.and(
                    root.get("action").in("USER_SCOPE_PAIR_GRANTED", "SYSTEM_SCOPE_GRANT"),
                    cb.equal(root.get("outcome"), "SUCCESS"));
            List<SecurityAuditEvent> events = auditEventRepository.findAll(spec);
            for (SecurityAuditEvent ev : events) {
                Long uid = null;
                String sysKey = null;
                if (ev.getDetailsJson() != null && !ev.getDetailsJson().isBlank()) {
                    try {
                        JsonNode node = objectMapper.readTree(ev.getDetailsJson());
                        if (node.hasNonNull("targetUserId")) {
                            uid = node.get("targetUserId").asLong();
                        }
                        if (node.hasNonNull("systemKey")) {
                            sysKey = node.get("systemKey").asText();
                        }
                    } catch (Exception ignored) {
                        // Ignore malformed historical audit JSON safely; missing evidence triggers review.
                    }
                }
                if (uid == null && ev.getTargetId() != null && !ev.getTargetId().isBlank()) {
                    try {
                        uid = Long.parseLong(ev.getTargetId().trim());
                    } catch (NumberFormatException ignored) {
                        // Ignore non-numeric targetId.
                    }
                }
                if (uid == null || sysKey == null || sysKey.isBlank()) {
                    continue;
                }
                String userSysKey = uid + "|" + sysKey.trim();
                if ("SYSTEM_SCOPE_GRANT".equals(ev.getAction())) {
                    systemGrantAuditCounts.merge(userSysKey, 1, Integer::sum);
                    if (ev.getOccurredAt() != null) {
                        earliestSystemGrantAt.merge(userSysKey, ev.getOccurredAt(),
                                (a, b) -> a.isBefore(b) ? a : b);
                    }
                } else if ("USER_SCOPE_PAIR_GRANTED".equals(ev.getAction())) {
                    pairedGrantAuditCounts.merge(userSysKey, 1, Integer::sum);
                }
            }
        }

        List<HistoricalDirectClassification> entries = new ArrayList<>(activeUserDirect.size());
        Set<Long> seenPairIds = new HashSet<>();
        List<ObsAccessHistoricalAdjudication> toPersist = new ArrayList<>();
        int nativeCount = 0;
        int legacyApiOriginCount = 0;
        int ambiguousCount = 0;
        Instant now = Instant.now();

        for (ObsUserScopePair row : activeUserDirect) {
            seenPairIds.add(row.getId());
            String userSysKey = row.getUserId() + "|" + row.getSystemKey();
            String tripleKey = row.getUserId() + "|" + row.getPermissionCode() + "|" + row.getSystemKey();
            boolean hasLegacyScopeRow = legacyScopeKeys.contains(userSysKey);
            int sysGrantCount = systemGrantAuditCounts.getOrDefault(userSysKey, 0);
            int pairedGrantCount = pairedGrantAuditCounts.getOrDefault(userSysKey, 0);

            ObsAccessHistoricalAdjudication existingAdj = existingAdjByPairId.get(row.getId());
            if (existingAdj != null) {
                if (ObsAccessHistoricalAdjudication.STATUS_OPEN.equals(existingAdj.getStatus())) {
                    // NEVER auto-clear an existing OPEN adjudication!
                    if (CLASS_PROVABLY_LEGACY_API_ORIGIN.equals(existingAdj.getDetectedClassification())) {
                        legacyApiOriginCount++;
                    } else {
                        ambiguousCount++;
                    }
                    entries.add(new HistoricalDirectClassification(
                            row.getId(), row.getUserId(), row.getPermissionCode(), row.getSystemKey(),
                            row.getSourceId(), row.getApprovalRef(),
                            existingAdj.getDetectedClassification(), existingAdj.getDetectedReason(),
                            hasLegacyScopeRow, sysGrantCount, pairedGrantCount,
                            existingAdj.getStatus(), existingAdj.getVersion()));
                } else if (ObsAccessHistoricalAdjudication.STATUS_RESOLVED_NATIVE_DIRECT.equals(existingAdj.getStatus())) {
                    nativeCount++;
                    entries.add(new HistoricalDirectClassification(
                            row.getId(), row.getUserId(), row.getPermissionCode(), row.getSystemKey(),
                            row.getSourceId(), row.getApprovalRef(),
                            CLASS_PROVABLY_NATIVE_USER_DIRECT, existingAdj.getDetectedReason(),
                            hasLegacyScopeRow, sysGrantCount, pairedGrantCount,
                            existingAdj.getStatus(), existingAdj.getVersion()));
                } else {
                    // Explicitly resolved as RECLASSIFIED / RETIRED (pair normally revoked; show resolved status).
                    entries.add(new HistoricalDirectClassification(
                            row.getId(), row.getUserId(), row.getPermissionCode(), row.getSystemKey(),
                            row.getSourceId(), row.getApprovalRef(),
                            existingAdj.getDetectedClassification(), existingAdj.getDetectedReason(),
                            hasLegacyScopeRow, sysGrantCount, pairedGrantCount,
                            existingAdj.getStatus(), existingAdj.getVersion()));
                }
                continue;
            }

            boolean isLegacyCompatRef = "legacy-compat-api".equals(row.getApprovalRef());
            boolean hasAnyLegacyApiDirectForTriple = anyLegacyApiDirectKeys.contains(tripleKey);
            Instant earliestSysGrant = earliestSystemGrantAt.get(userSysKey);
            Instant earliestLegacyApiDirect = earliestLegacyApiDirectAtByTriple.get(tripleKey);
            // A SYSTEM_SCOPE_GRANT occurring before any LEGACY_API_DIRECT existed (or when none exists)
            // is NEVER excused by a later LEGACY_API_DIRECT grant!
            boolean unexplainedSystemGrant = sysGrantCount > 0
                    && (earliestLegacyApiDirect == null
                        || (earliestSysGrant != null && earliestSysGrant.isBefore(earliestLegacyApiDirect)));

            String classification;
            String reason;
            if (isLegacyCompatRef) {
                if (hasLegacyScopeRow && sysGrantCount > 0 && pairedGrantCount == 0) {
                    classification = CLASS_PROVABLY_LEGACY_API_ORIGIN;
                    reason = "LEGACY_COMPAT_API_REF_WITH_SYSTEM_SCOPE_GRANT_AUDIT";
                    legacyApiOriginCount++;
                } else {
                    classification = CLASS_AMBIGUOUS_MANUAL_REVIEW_REQUIRED;
                    reason = pairedGrantCount > 0
                            ? "LEGACY_COMPAT_API_REF_WITH_CONFLICTING_PAIRED_AUDIT"
                            : "LEGACY_COMPAT_API_REF_MISSING_EVIDENCE";
                    ambiguousCount++;
                }
            } else if (hasLegacyScopeRow && unexplainedSystemGrant && pairedGrantCount > 0) {
                classification = CLASS_AMBIGUOUS_MANUAL_REVIEW_REQUIRED;
                reason = "MIXED_SYSTEM_AND_PAIRED_GRANT_AUDIT_WITHOUT_CONTEMPORANEOUS_LEGACY_API_DIRECT";
                ambiguousCount++;
            } else if (hasLegacyScopeRow && pairedGrantCount == 0 && !hasAnyLegacyApiDirectForTriple) {
                classification = CLASS_AMBIGUOUS_MANUAL_REVIEW_REQUIRED;
                reason = "UNPROVEN_DIRECT_WITH_LEGACY_ROW_NO_PAIRED_AUDIT";
                ambiguousCount++;
            } else {
                classification = CLASS_PROVABLY_NATIVE_USER_DIRECT;
                reason = pairedGrantCount > 0
                        ? "NATIVE_PAIRED_GRANT_AUDIT_PRESENT"
                        : "NO_LEGACY_API_ORIGIN_EVIDENCE";
                nativeCount++;
            }

            String adjStatus = null;
            Long adjVersion = null;
            if (!CLASS_PROVABLY_NATIVE_USER_DIRECT.equals(classification)) {
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("hasLegacyScopeRow", hasLegacyScopeRow);
                evidence.put("sysGrantCount", sysGrantCount);
                evidence.put("pairedGrantCount", pairedGrantCount);
                evidence.put("unexplainedSystemGrant", unexplainedSystemGrant);
                if (earliestSysGrant != null) {
                    evidence.put("earliestSystemGrantAt", earliestSysGrant.toString());
                }
                if (earliestLegacyApiDirect != null) {
                    evidence.put("earliestLegacyApiDirectAt", earliestLegacyApiDirect.toString());
                }
                if (row.getApprovalRef() != null) {
                    evidence.put("approvalRef", row.getApprovalRef());
                }
                ObsAccessHistoricalAdjudication newAdj = ObsAccessHistoricalAdjudication.builder()
                        .pairId(row.getId())
                        .userId(row.getUserId())
                        .permissionCode(row.getPermissionCode())
                        .systemKey(row.getSystemKey())
                        .sourceId(row.getSourceId())
                        .detectedClassification(classification)
                        .detectedReason(reason)
                        .evidenceJson(toJson(evidence))
                        .status(ObsAccessHistoricalAdjudication.STATUS_OPEN)
                        .createdAt(now)
                        .updatedAt(now)
                        .build();
                toPersist.add(newAdj);
                adjStatus = ObsAccessHistoricalAdjudication.STATUS_OPEN;
                adjVersion = 0L;
            }

            entries.add(new HistoricalDirectClassification(
                    row.getId(),
                    row.getUserId(),
                    row.getPermissionCode(),
                    row.getSystemKey(),
                    row.getSourceId(),
                    row.getApprovalRef(),
                    classification,
                    reason,
                    hasLegacyScopeRow,
                    sysGrantCount,
                    pairedGrantCount,
                    adjStatus,
                    adjVersion));
        }

        // Persist newly detected OPEN adjudications durably in REQUIRES_NEW so throwing 409 in
        // shadow-diff / cutover does NOT roll them back!
        if (!toPersist.isEmpty() && adjudicationRepository != null) {
            persistOpenAdjudicationsDurably(toPersist);
        }

        // Include any pre-existing OPEN adjudications whose underlying pair is no longer active USER_DIRECT
        // (e.g. edited, revoked, or removed outside the controlled resolution flow) — NEVER auto-clear!
        for (ObsAccessHistoricalAdjudication adj : existingAdjByPairId.values()) {
            if (!ObsAccessHistoricalAdjudication.STATUS_OPEN.equals(adj.getStatus())
                    || seenPairIds.contains(adj.getPairId())) {
                continue;
            }
            if (CLASS_PROVABLY_LEGACY_API_ORIGIN.equals(adj.getDetectedClassification())) {
                legacyApiOriginCount++;
            } else {
                ambiguousCount++;
            }
            String userSysKey = adj.getUserId() + "|" + adj.getSystemKey();
            entries.add(new HistoricalDirectClassification(
                    adj.getPairId(),
                    adj.getUserId(),
                    adj.getPermissionCode(),
                    adj.getSystemKey(),
                    adj.getSourceId(),
                    null,
                    adj.getDetectedClassification(),
                    adj.getDetectedReason(),
                    legacyScopeKeys.contains(userSysKey),
                    systemGrantAuditCounts.getOrDefault(userSysKey, 0),
                    pairedGrantAuditCounts.getOrDefault(userSysKey, 0),
                    adj.getStatus(),
                    adj.getVersion()));
        }

        boolean cutoverBlocked = ambiguousCount > 0 || legacyApiOriginCount > 0
                || (adjudicationRepository != null
                    && adjudicationRepository.existsByStatus(ObsAccessHistoricalAdjudication.STATUS_OPEN));
        return new HistoricalDirectAuditReport(
                activeUserDirect.size(),
                nativeCount,
                legacyApiOriginCount,
                ambiguousCount,
                cutoverBlocked,
                List.copyOf(entries));
    }

    private void persistOpenAdjudicationsDurably(List<ObsAccessHistoricalAdjudication> candidates) {
        Runnable writer = () -> {
            for (ObsAccessHistoricalAdjudication adj : candidates) {
                if (adjudicationRepository.findByPairId(adj.getPairId()).isPresent()) {
                    continue;
                }
                try {
                    adjudicationRepository.saveAndFlush(adj);
                } catch (DataIntegrityViolationException ignored) {
                    // Concurrent scan already persisted the OPEN adjudication for this pairId.
                }
            }
        };
        if (requiresNewTx != null) {
            requiresNewTx.executeWithoutResult(status -> writer.run());
        } else {
            writer.run();
        }
    }

    private static String extractBatchIdFromSourceId(String sourceId) {
        if (sourceId == null || !sourceId.startsWith("mig:")) {
            return null;
        }
        int nextColon = sourceId.indexOf(':', 4);
        if (nextColon <= 4) {
            return null;
        }
        return sourceId.substring(4, nextColon);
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
