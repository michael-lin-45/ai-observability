package com.observability.dto;

import com.observability.metrics.catalog.MetricCatalogDocument;

import java.util.List;

public final class MetricDictionaryDtos {

    private MetricDictionaryDtos() { }

    public record RevisionRequest(long revision) { }

    public record EntryMutation(long revision, MetricCatalogDocument entry) { }

    public record ImportCommitRequest(long revision) { }

    public record PublishRequest(long revision, String changeSummary) { }

    public record RestoreRequest(long versionId, long revision) { }

    public record DictionaryEntriesResponse(
            List<MetricCatalogDocument> items,
            long total,
            int page,
            int size,
            long revision,
            String versionCode,
            String contentSha256,
            Integer contentHashVersion) {
        public DictionaryEntriesResponse(
                List<MetricCatalogDocument> items,
                long total,
                int page,
                int size,
                long revision,
                String versionCode,
                String contentSha256) {
            this(items, total, page, size, revision, versionCode, contentSha256, 1);
        }

        public DictionaryEntriesResponse {
            items = List.copyOf(items);
        }
    }
}
