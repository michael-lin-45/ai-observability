package com.observability.security;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.AuthPermission;
import com.observability.model.AuthRole;
import com.observability.model.AuthUser;
import com.observability.model.ObsAccessMigration;
import com.observability.model.ObsRoleSystemScope;
import com.observability.model.ObsUserScopePair;
import com.observability.model.ObsUserSystemScope;
import com.observability.repository.AccessMigrationRepository;
import com.observability.repository.AuthUserRepository;
import com.observability.repository.RoleSystemScopeRepository;
import com.observability.repository.UserScopePairRepository;
import com.observability.repository.UserSystemScopeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Authoritative paired effective authorization engine (Topic 87 §3.1).
 * Effective permissions are ordered pairs (permissionCode, systemKey) with traceable provenance.
 */
@Service
public class PairedAccessService {

    public static final String SUPER_ADMIN_ROLE = "SUPER_ADMIN";
    public static final String SOURCE_SUPER_ADMIN = "SUPER_ADMIN";
    public static final String SOURCE_ROLE = "ROLE";
    public static final String SOURCE_LEGACY_UNMIGRATED = "LEGACY_UNMIGRATED";

    public static String migrationSourcePrefix(String batchId) {
        return "mig:" + (batchId == null ? "" : batchId.trim()) + ":";
    }

    private final AuthUserRepository userRepository;
    private final RoleSystemScopeRepository roleSystemScopeRepository;
    private final UserScopePairRepository userScopePairRepository;
    private final UserSystemScopeRepository userSystemScopeRepository;
    private final AccessMigrationRepository accessMigrationRepository;
    private final SystemDirectory systemDirectory;

    public PairedAccessService(AuthUserRepository userRepository,
                               RoleSystemScopeRepository roleSystemScopeRepository,
                               UserScopePairRepository userScopePairRepository,
                               UserSystemScopeRepository userSystemScopeRepository,
                               AccessMigrationRepository accessMigrationRepository,
                               SystemDirectory systemDirectory) {
        this.userRepository = userRepository;
        this.roleSystemScopeRepository = roleSystemScopeRepository;
        this.userScopePairRepository = userScopePairRepository;
        this.userSystemScopeRepository = userSystemScopeRepository;
        this.accessMigrationRepository = accessMigrationRepository;
        this.systemDirectory = systemDirectory;
    }

    public record AccessSource(
            String sourceKind,
            String sourceId,
            Long sourceRoleId,
            String sourceRoleCode,
            String approvalRef) {
    }

    public record AccessPair(String permissionCode, String systemKey) implements Comparable<AccessPair> {
        private static final Comparator<AccessPair> ORDER = Comparator
                .comparing(AccessPair::permissionCode, Comparator.nullsLast(String::compareTo))
                .thenComparing(AccessPair::systemKey, Comparator.nullsLast(String::compareTo));

        @Override
        public int compareTo(AccessPair other) {
            return ORDER.compare(this, other);
        }
    }

    public record EffectiveAccessResolution(
            Long userId,
            String username,
            boolean enabled,
            Set<String> roleCodes,
            Map<String, List<String>> systemsByPermission,
            Map<AccessPair, List<AccessSource>> pairSources) {

        public Set<String> visibleSystemsUnion() {
            TreeSet<String> union = new TreeSet<>();
            systemsByPermission.values().forEach(union::addAll);
            return Set.copyOf(union);
        }

        public Set<String> systemsForPermission(String permissionCode) {
            if (permissionCode == null || permissionCode.isBlank()) {
                return visibleSystemsUnion();
            }
            List<String> list = systemsByPermission.get(permissionCode.trim());
            return list == null ? Set.of() : Set.copyOf(list);
        }
    }

    /** Active registered systems D; ignores blank, marker '*', and disabled/deregistered systems. */
    public Set<String> activeRegisteredSystems() {
        return systemDirectory.systems().stream()
                .filter(Objects::nonNull)
                .filter(s -> s.systemKey() != null && !s.systemKey().isBlank())
                .filter(s -> !SystemScopeBootstrap.SEEDED_MARKER.equals(s.systemKey().trim()))
                .filter(s -> s.status() == null || "ACTIVE".equalsIgnoreCase(s.status().trim()))
                .map(s -> s.systemKey().trim())
                .collect(Collectors.toCollection(TreeSet::new));
    }

    public boolean isActiveRegisteredSystem(String systemKey) {
        if (systemKey == null || systemKey.isBlank()) {
            return false;
        }
        String trimmed = systemKey.trim();
        if (SystemScopeBootstrap.SEEDED_MARKER.equals(trimmed)) {
            return false;
        }
        return activeRegisteredSystems().contains(trimmed);
    }

    @Transactional(readOnly = true)
    public EffectiveAccessResolution resolve(CurrentUserPrincipal principal) {
        if (principal == null || principal.getUserId() == null) {
            return empty(null, null, false);
        }
        return resolve(principal.getUserId());
    }

    @Transactional(readOnly = true)
    public EffectiveAccessResolution resolve(Long userId) {
        if (userId == null) {
            return empty(null, null, false);
        }
        AuthUser user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return empty(userId, null, false);
        }
        return resolveEntity(user);
    }

    public record MemberPairDiff(
            Long userId,
            Set<AccessPair> addedPairs,
            Set<AccessPair> removedPairs) {
    }

    public record MemberSourceLoss(
            Long userId,
            AccessPair pair,
            List<AccessSource> remainingSources) {
    }

    public record MutationImpact(
            Set<AccessPair> effectiveAddedPairs,
            Set<AccessPair> effectiveRemovedPairs,
            List<MemberPairDiff> memberDiffs,
            List<MemberSourceLoss> remainingSourceImpacts) {
    }

    /**
     * True iff the row represents a paired-managed legacy grant (LEGACY_COMPAT or LEGACY_API_DIRECT)
     * that is committed (ACTIVE or formally REVOKED).
     * Never matches uncommitted migration candidates (STAGED / DISCARDED) or supplemental USER_DIRECT grants (A, B, N).
     */
    static boolean isPairedManagedLegacyRow(ObsUserScopePair pair) {
        if (pair == null) {
            return false;
        }
        boolean isLegacyManagedKind = ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())
                || ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(pair.getSourceKind());
        if (!isLegacyManagedKind) {
            return false;
        }
        return ObsUserScopePair.STATUS_ACTIVE.equalsIgnoreCase(pair.getStatus())
                || ObsUserScopePair.STATUS_REVOKED.equalsIgnoreCase(pair.getStatus());
    }

    @Transactional(readOnly = true)
    public EffectiveAccessResolution resolveEntity(AuthUser user) {
        return resolveEntity(user, true);
    }

    /**
     * Evaluates effective access strictly as if migration cutover is COMPLETED
     * (disabling Step 3 LEGACY_UNMIGRATED pre-migration fallback). Live STAGED rows are excluded.
     */
    @Transactional(readOnly = true)
    public EffectiveAccessResolution resolveEntityStrictPostCutover(AuthUser user) {
        return resolveEntityInternal(user, false, null, null, null, null, null);
    }

    /**
     * Evaluates effective access strictly post-cutover for a specific migration batch:
     * Step 3 LEGACY_UNMIGRATED fallback is disabled, ACTIVE pairs are included, and ONLY
     * STAGED pairs belonging to {@code batchId} are included (R2 staging isolation).
     */
    @Transactional(readOnly = true)
    public EffectiveAccessResolution resolveEntityForMigrationBatch(AuthUser user, String batchId) {
        String prefix = (batchId == null || batchId.isBlank()) ? null : migrationSourcePrefix(batchId);
        return resolveEntityInternal(user, false, prefix, null, null, null, null);
    }

    @Transactional(readOnly = true)
    public EffectiveAccessResolution resolveEntity(AuthUser user, boolean allowPreMigrationFallback) {
        return resolveEntityInternal(user, allowPreMigrationFallback, null, null, null, null, null);
    }

    /**
     * Simulates exact per-member effective (permission, systemKey) diffs caused by updating
     * a role's permissions and/or system scopes (R1 member-impact diff engine).
     */
    @Transactional(readOnly = true)
    public List<MemberPairDiff> simulateRoleMutationDiff(AuthRole targetRole,
                                                         Set<String> nextPerms,
                                                         Set<String> nextRoleSystems,
                                                         Collection<AuthUser> affectedUsers) {
        return simulateRoleMutationImpact(targetRole, nextPerms, nextRoleSystems, affectedUsers, Set.of()).memberDiffs();
    }

    /**
     * Unified mutation impact calculator for role edits (R1, C, D): computes exact per-member
     * effective additions, effective removals (including lost legacy fallback), and post-change
     * remaining provenance sources for every removed or source-impacted pair.
     */
    @Transactional(readOnly = true)
    public MutationImpact simulateRoleMutationImpact(AuthRole targetRole,
                                                     Set<String> nextPerms,
                                                     Set<String> nextRoleSystems,
                                                     Collection<AuthUser> affectedUsers,
                                                     Set<AccessPair> roleDeclaredRemovedPairs) {
        if (targetRole == null || targetRole.getId() == null || affectedUsers == null || affectedUsers.isEmpty()) {
            return new MutationImpact(Set.of(), Set.of(), List.of(), List.of());
        }
        Set<String> normalizedPerms = nextPerms == null ? Set.of() : Set.copyOf(nextPerms);
        Set<String> normalizedSystems = nextRoleSystems == null ? Set.of() : Set.copyOf(nextRoleSystems);
        Set<AccessPair> declaredRemoved = roleDeclaredRemovedPairs == null ? Set.of() : roleDeclaredRemovedPairs;

        TreeSet<AccessPair> unionAdded = new TreeSet<>();
        TreeSet<AccessPair> unionRemoved = new TreeSet<>();
        List<MemberPairDiff> diffs = new ArrayList<>();
        List<MemberSourceLoss> sourceLosses = new ArrayList<>();

        for (AuthUser member : affectedUsers) {
            if (member == null || member.getId() == null) {
                continue;
            }
            EffectiveAccessResolution beforeRes = resolveEntityInternal(member, true, null, null, null, null, null);
            EffectiveAccessResolution afterRes = resolveEntityInternal(member, true, null,
                    targetRole.getId(), normalizedPerms, normalizedSystems, null);
            Set<AccessPair> beforePairs = beforeRes.pairSources().keySet();
            Set<AccessPair> afterPairs = afterRes.pairSources().keySet();

            TreeSet<AccessPair> added = new TreeSet<>(afterPairs);
            added.removeAll(beforePairs);
            TreeSet<AccessPair> removed = new TreeSet<>(beforePairs);
            removed.removeAll(afterPairs);

            unionAdded.addAll(added);
            unionRemoved.addAll(removed);
            diffs.add(new MemberPairDiff(member.getId(), Set.copyOf(added), Set.copyOf(removed)));

            // Collect remaining sources for every pair that was declared removed from the role,
            // truly lost by this member, OR lost at least one provenance source while kept by another (Round 4 D).
            TreeSet<AccessPair> impactedRemovedPairs = new TreeSet<>(declaredRemoved);
            impactedRemovedPairs.addAll(removed);
            for (Map.Entry<AccessPair, List<AccessSource>> beforeEntry : beforeRes.pairSources().entrySet()) {
                AccessPair pair = beforeEntry.getKey();
                List<AccessSource> afterSources = afterRes.pairSources().getOrDefault(pair, List.of());
                if (afterSources.size() < beforeEntry.getValue().size()
                        || !afterSources.containsAll(beforeEntry.getValue())) {
                    impactedRemovedPairs.add(pair);
                }
            }
            for (AccessPair pair : impactedRemovedPairs) {
                if (!beforePairs.contains(pair) && !declaredRemoved.contains(pair)) {
                    continue;
                }
                List<AccessSource> remaining = afterRes.pairSources().getOrDefault(pair, List.of());
                sourceLosses.add(new MemberSourceLoss(member.getId(), pair, remaining));
            }
        }
        return new MutationImpact(
                Set.copyOf(unionAdded),
                Set.copyOf(unionRemoved),
                List.copyOf(diffs),
                List.copyOf(sourceLosses));
    }

    /**
     * Simulates exact effective (permission, systemKey) diff caused by replacing a user's roles
     * (catches both direct role additions and implicit Step 3 fallback activation when removing scoped roles).
     */
    @Transactional(readOnly = true)
    public MemberPairDiff simulateUserRolesMutationDiff(AuthUser targetUser, Collection<AuthRole> nextRoles) {
        Set<AuthRole> replacement = nextRoles == null ? Set.of() : new LinkedHashSet<>(nextRoles);
        if (targetUser == null || targetUser.getId() == null) {
            AuthUser synthetic = AuthUser.builder()
                    .id(-1L)
                    .username("__new_user__")
                    .enabled(true)
                    .roles(replacement)
                    .build();
            Set<AccessPair> after = resolveEntityInternal(synthetic, false, null, null, null, null, replacement)
                    .pairSources().keySet();
            return new MemberPairDiff(null, Set.copyOf(after), Set.of());
        }
        Set<AccessPair> before = resolveEntityInternal(targetUser, true, null, null, null, null, null)
                .pairSources().keySet();
        Set<AccessPair> after = resolveEntityInternal(targetUser, true, null, null, null, null, replacement)
                .pairSources().keySet();
        TreeSet<AccessPair> added = new TreeSet<>(after);
        added.removeAll(before);
        TreeSet<AccessPair> removed = new TreeSet<>(before);
        removed.removeAll(after);
        return new MemberPairDiff(targetUser.getId(), Set.copyOf(added), Set.copyOf(removed));
    }

    private EffectiveAccessResolution resolveEntityInternal(AuthUser user,
                                                            boolean allowPreMigrationFallback,
                                                            String stagedBatchPrefix,
                                                            Long overrideRoleId,
                                                            Set<String> overrideRolePerms,
                                                            Set<String> overrideRoleSystems,
                                                            Collection<AuthRole> overrideUserRoles) {
        if (user == null || user.getId() == null) {
            return empty(null, null, false);
        }
        if (!user.isEnabled()) {
            return empty(user.getId(), user.getUsername(), false);
        }
        Set<String> activeSystems = activeRegisteredSystems();
        Collection<AuthRole> roles = overrideUserRoles != null
                ? overrideUserRoles
                : (user.getRoles() == null ? Set.of() : user.getRoles());
        Map<Long, AuthRole> roleById = new LinkedHashMap<>();
        Map<Long, Set<String>> permsByRoleId = new LinkedHashMap<>();
        Set<String> roleCodes = new TreeSet<>();
        Set<String> userPermissions = new TreeSet<>();

        for (AuthRole role : roles) {
            if (role == null) {
                continue;
            }
            if (role.getCode() != null) {
                roleCodes.add(role.getCode());
            }
            Set<String> rolePerms = new TreeSet<>();
            if (overrideRoleId != null && Objects.equals(overrideRoleId, role.getId()) && overrideRolePerms != null) {
                rolePerms.addAll(overrideRolePerms);
                userPermissions.addAll(overrideRolePerms);
            } else if (role.getPermissions() != null) {
                for (AuthPermission perm : role.getPermissions()) {
                    if (perm != null && perm.getCode() != null) {
                        rolePerms.add(perm.getCode());
                        userPermissions.add(perm.getCode());
                    }
                }
            }
            if (role.getId() != null) {
                roleById.put(role.getId(), role);
                permsByRoleId.put(role.getId(), rolePerms);
            }
        }

        Map<AccessPair, List<AccessSource>> pairSources = new TreeMap<>();

        // SUPER_ADMIN retains registered-system scope special case, while STILL enforcing functional permissions.
        if (roleCodes.contains(SUPER_ADMIN_ROLE)) {
            AccessSource superSource = new AccessSource(SOURCE_SUPER_ADMIN, SOURCE_SUPER_ADMIN, 0L, SUPER_ADMIN_ROLE, null);
            for (String perm : userPermissions) {
                for (String sys : activeSystems) {
                    addSource(pairSources, new AccessPair(perm, sys), superSource);
                }
            }
            return buildResolution(user, roleCodes, pairSources);
        }

        // 1. Role-scoped grants: obs_role_system_scope(r) ∩ D for each permission held by role r.
        boolean hasAnyRoleScope = false;
        if (!roleById.isEmpty()) {
            Set<Long> queryRoleIds = new LinkedHashSet<>(roleById.keySet());
            boolean hasOverrideSystems = overrideRoleId != null && overrideRoleSystems != null && roleById.containsKey(overrideRoleId);
            if (hasOverrideSystems) {
                queryRoleIds.remove(overrideRoleId);
            }
            if (!queryRoleIds.isEmpty()) {
                List<ObsRoleSystemScope> roleScopes = roleSystemScopeRepository.findByRoleIdIn(queryRoleIds);
                if (!roleScopes.isEmpty()) {
                    hasAnyRoleScope = true;
                }
                for (ObsRoleSystemScope scope : roleScopes) {
                    String sys = scope.getSystemKey();
                    if (sys == null || !activeSystems.contains(sys)) {
                        continue;
                    }
                    AuthRole role = roleById.get(scope.getRoleId());
                    Set<String> rolePerms = permsByRoleId.getOrDefault(scope.getRoleId(), Set.of());
                    if (role == null || rolePerms.isEmpty()) {
                        continue;
                    }
                    AccessSource source = new AccessSource(
                            SOURCE_ROLE,
                            String.valueOf(role.getId()),
                            role.getId(),
                            role.getCode(),
                            null);
                    for (String perm : rolePerms) {
                        addSource(pairSources, new AccessPair(perm, sys), source);
                    }
                }
            }
            if (hasOverrideSystems) {
                if (!overrideRoleSystems.isEmpty()) {
                    hasAnyRoleScope = true;
                }
                AuthRole role = roleById.get(overrideRoleId);
                Set<String> rolePerms = permsByRoleId.getOrDefault(overrideRoleId, Set.of());
                if (role != null && !rolePerms.isEmpty()) {
                    AccessSource source = new AccessSource(
                            SOURCE_ROLE,
                            String.valueOf(role.getId()),
                            role.getId(),
                            role.getCode(),
                            null);
                    for (String sys : overrideRoleSystems) {
                        if (sys == null || !activeSystems.contains(sys)) {
                            continue;
                        }
                        for (String perm : rolePerms) {
                            addSource(pairSources, new AccessPair(perm, sys), source);
                        }
                    }
                }
            }
        }

        // Compute migration cutover status FIRST: post-cutover online authorization reads ONLY
        // obs_user_scope_pair / obs_role_system_scope and NEVER touches obs_user_system_scope (Topic 87 Round 8, Pillar A).
        boolean migrationCompleted = accessMigrationRepository.existsByStatus(ObsAccessMigration.STATUS_COMPLETED);

        // 2. User scope pairs (LEGACY_COMPAT, LEGACY_API_DIRECT & USER_DIRECT).
        // Live resolution strictly ignores STAGED and DISCARDED candidate rows; Step 3 legacy fallback
        // is ONLY suppressed by paired-managed legacy rows (LEGACY_COMPAT or LEGACY_API_DIRECT, ACTIVE or REVOKED),
        // never by STAGED, DISCARDED, or supplemental USER_DIRECT grants (Round 4 A & B, Round 7 N).
        List<ObsUserScopePair> allUserPairs = user.getId() > 0
                ? userScopePairRepository.findByUserId(user.getId())
                : List.of();
        Set<String> pairedManagedLegacySystems = allUserPairs.stream()
                .filter(PairedAccessService::isPairedManagedLegacyRow)
                .map(ObsUserScopePair::getSystemKey)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        // Pre-cutover ONLY: read legacy obs_user_system_scope for Step 3 fallback and pre-cutover LEGACY_COMPAT.
        Set<String> currentLegacySystems = Set.of();
        if (!migrationCompleted && user.getId() > 0) {
            currentLegacySystems = userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(user.getId()).stream()
                    .map(ObsUserSystemScope::getSystemKey)
                    .filter(Objects::nonNull)
                    .filter(k -> !SystemScopeBootstrap.SEEDED_MARKER.equals(k))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        }

        for (ObsUserScopePair pair : allUserPairs) {
            boolean isActive = ObsUserScopePair.STATUS_ACTIVE.equalsIgnoreCase(pair.getStatus());
            boolean isMatchingStaged = stagedBatchPrefix != null
                    && ObsUserScopePair.STATUS_STAGED.equalsIgnoreCase(pair.getStatus())
                    && pair.getSourceId() != null
                    && pair.getSourceId().startsWith(stagedBatchPrefix);
            if (!isActive && !isMatchingStaged) {
                continue;
            }
            String sys = pair.getSystemKey();
            String perm = pair.getPermissionCode();
            if (sys == null || perm == null || !activeSystems.contains(sys) || !userPermissions.contains(perm)) {
                continue;
            }
            if (ObsUserScopePair.SOURCE_LEGACY_COMPAT.equals(pair.getSourceKind())) {
                if (!migrationCompleted && !currentLegacySystems.contains(sys)) {
                    continue;
                }
                Long sourceRoleId = pair.getSourceRoleId();
                if (sourceRoleId == null || !roleById.containsKey(sourceRoleId)) {
                    continue;
                }
                if (!permsByRoleId.getOrDefault(sourceRoleId, Set.of()).contains(perm)) {
                    continue;
                }
                AuthRole sourceRole = roleById.get(sourceRoleId);
                addSource(pairSources, new AccessPair(perm, sys), new AccessSource(
                        ObsUserScopePair.SOURCE_LEGACY_COMPAT,
                        pair.getSourceId(),
                        sourceRoleId,
                        sourceRole.getCode(),
                        pair.getApprovalRef()));
            } else if (ObsUserScopePair.SOURCE_USER_DIRECT.equals(pair.getSourceKind())) {
                addSource(pairSources, new AccessPair(perm, sys), new AccessSource(
                        ObsUserScopePair.SOURCE_USER_DIRECT,
                        pair.getSourceId(),
                        0L,
                        null,
                        pair.getApprovalRef()));
            } else if (ObsUserScopePair.SOURCE_LEGACY_API_DIRECT.equals(pair.getSourceKind())) {
                addSource(pairSources, new AccessPair(perm, sys), new AccessSource(
                        ObsUserScopePair.SOURCE_LEGACY_API_DIRECT,
                        pair.getSourceId(),
                        0L,
                        null,
                        pair.getApprovalRef()));
            }
        }

        // 3. Pre-migration legacy fallback: ONLY if caller allows pre-migration fallback, migration is not COMPLETED,
        // user has no role-scope rows, and NO paired-managed legacy row (ACTIVE or REVOKED) exists for (userId, sys).
        if (allowPreMigrationFallback && !migrationCompleted && !hasAnyRoleScope) {
            for (String sys : currentLegacySystems) {
                if (!activeSystems.contains(sys) || pairedManagedLegacySystems.contains(sys)) {
                    continue;
                }
                AccessSource legacySource = new AccessSource(
                        SOURCE_LEGACY_UNMIGRATED,
                        "legacy:" + user.getId() + ":" + sys,
                        0L,
                        null,
                        null);
                for (String perm : userPermissions) {
                    addSource(pairSources, new AccessPair(perm, sys), legacySource);
                }
            }
        }

        return buildResolution(user, roleCodes, pairSources);
    }

    /**
     * Returns active legacy system keys that would still be activated via Step 3 pre-migration fallback.
     */
    @Transactional(readOnly = true)
    public Set<String> unmigratedLegacySystems(AuthUser user) {
        if (user == null || user.getId() == null || !user.isEnabled()) {
            return Set.of();
        }
        if (accessMigrationRepository.existsByStatus(ObsAccessMigration.STATUS_COMPLETED)) {
            return Set.of();
        }
        Set<String> activeSystems = activeRegisteredSystems();
        Set<String> pairedManagedLegacySystems = userScopePairRepository.findByUserId(user.getId()).stream()
                .filter(PairedAccessService::isPairedManagedLegacyRow)
                .map(ObsUserScopePair::getSystemKey)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(user.getId()).stream()
                .map(ObsUserSystemScope::getSystemKey)
                .filter(Objects::nonNull)
                .filter(k -> !SystemScopeBootstrap.SEEDED_MARKER.equals(k))
                .filter(activeSystems::contains)
                .filter(k -> !pairedManagedLegacySystems.contains(k))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /**
     * Computes exact legacy baseline (permission, systemKey) pairs for migration shadow-diff.
     */
    @Transactional(readOnly = true)
    public Set<AccessPair> computeLegacyBaselinePairs(AuthUser user, Set<String> activeSystems) {
        if (user == null || user.getId() == null || !user.isEnabled()) {
            return Set.of();
        }
        Set<String> roleCodes = new TreeSet<>();
        Set<String> userPermissions = new TreeSet<>();
        if (user.getRoles() != null) {
            for (AuthRole role : user.getRoles()) {
                if (role == null) {
                    continue;
                }
                if (role.getCode() != null) {
                    roleCodes.add(role.getCode());
                }
                if (role.getPermissions() != null) {
                    for (AuthPermission perm : role.getPermissions()) {
                        if (perm != null && perm.getCode() != null) {
                            userPermissions.add(perm.getCode());
                        }
                    }
                }
            }
        }
        Set<String> legacySystems;
        if (roleCodes.contains(SUPER_ADMIN_ROLE)) {
            legacySystems = activeSystems;
        } else {
            legacySystems = userSystemScopeRepository.findByUserIdOrderBySystemKeyAsc(user.getId()).stream()
                    .map(ObsUserSystemScope::getSystemKey)
                    .filter(Objects::nonNull)
                    .filter(k -> !SystemScopeBootstrap.SEEDED_MARKER.equals(k))
                    .filter(activeSystems::contains)
                    .collect(Collectors.toCollection(TreeSet::new));
        }
        TreeSet<AccessPair> pairs = new TreeSet<>();
        for (String perm : userPermissions) {
            for (String sys : legacySystems) {
                pairs.add(new AccessPair(perm, sys));
            }
        }
        return pairs;
    }

    public Set<String> visibleSystemsUnion(CurrentUserPrincipal principal) {
        return resolve(principal).visibleSystemsUnion();
    }

    public Set<String> effectiveSystemsForPermission(CurrentUserPrincipal principal, String permissionCode) {
        return resolve(principal).systemsForPermission(permissionCode);
    }

    private static void addSource(Map<AccessPair, List<AccessSource>> map, AccessPair pair, AccessSource source) {
        map.computeIfAbsent(pair, ignored -> new ArrayList<>()).add(source);
    }

    private static EffectiveAccessResolution buildResolution(AuthUser user,
                                                             Set<String> roleCodes,
                                                             Map<AccessPair, List<AccessSource>> pairSources) {
        Map<String, TreeSet<String>> byPermTemp = new TreeMap<>();
        Map<AccessPair, List<AccessSource>> immutableSources = new LinkedHashMap<>();
        for (Map.Entry<AccessPair, List<AccessSource>> entry : pairSources.entrySet()) {
            byPermTemp.computeIfAbsent(entry.getKey().permissionCode(), ignored -> new TreeSet<>())
                    .add(entry.getKey().systemKey());
            immutableSources.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        Map<String, List<String>> byPerm = new LinkedHashMap<>();
        for (Map.Entry<String, TreeSet<String>> entry : byPermTemp.entrySet()) {
            byPerm.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return new EffectiveAccessResolution(
                user.getId(),
                user.getUsername(),
                user.isEnabled(),
                Set.copyOf(roleCodes),
                Map.copyOf(byPerm),
                Map.copyOf(immutableSources));
    }

    private static EffectiveAccessResolution empty(Long userId, String username, boolean enabled) {
        return new EffectiveAccessResolution(userId, username, enabled, Set.of(), Map.of(), Map.of());
    }
}
