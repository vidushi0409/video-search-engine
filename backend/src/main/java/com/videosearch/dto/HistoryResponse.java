package com.videosearch.dto;

import com.videosearch.entity.SearchHistory;
import java.time.Instant;

/** One past search. */
public record HistoryResponse(long id, String queryType, String queryText, Integer resultCount,
        Integer latencyMs, Instant searchedAt) {

    public static HistoryResponse of(SearchHistory h) {
        return new HistoryResponse(h.getId(), h.getQueryType().name(), h.getQueryText(),
                h.getResultCount(), h.getLatencyMs(), h.getSearchedAt());
    }
}
