package com.videosearch.dto;

import java.util.List;

/** The answer to a search. noGoodMatch is true when no frame reached the minimum score. */
public record SearchResponse(long latencyMs, boolean noGoodMatch, List<ClipResponse> clips) {
}
