package com.videosearch.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * POST /api/search, e.g. {"query": "a red circle", "videoIds": [12], "tag": null,
 * "fromDate": "2026-12-01", "toDate": null, "topK": 10}. Only query is required.
 */
public record SearchRequest(String query, List<Long> videoIds, String tag, LocalDate fromDate,
        LocalDate toDate, Integer topK) {
}
