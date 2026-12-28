package com.observability.insight;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import com.observability.service.AgentPerformanceService;
import com.observability.service.SettingsService;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class InsightSnapshotWarmerTest {
    @Test
    void defaultViewUsesIncludedSystemsAndFullGrantRevision() {
        var snapshots = mock(InsightSnapshotService.class);
        var perf = mock(AgentPerformanceService.class);
        var directory = mock(SystemDirectory.class);
        var settings = mock(SettingsService.class);
        when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem("b", null, Set.of(), null, null),
                new RegisteredSystem("a", null, Set.of(), null, null)));
        when(settings.isIncludedInAll("a")).thenReturn(true);
        var warmer = new InsightSnapshotWarmer(snapshots, perf, directory, settings, true);
        warmer.warmDefaultViews();
        var scope = InsightScopeContext.of(List.of("a"), SystemScopeService.revisionOf(List.of("a", "b")));
        verify(snapshots).build("24h", scope);
        verify(snapshots).build("7d", scope);
        verify(perf, times(3)).getPerformance(any(), any(), anyString(), eq(new SystemQueryScope(null, Set.of("a"))));
        clearInvocations(snapshots, perf);
        when(settings.isIncludedInAll("a")).thenReturn(false);
        warmer.warmDefaultViews();
        verifyNoInteractions(snapshots, perf);
    }
}
