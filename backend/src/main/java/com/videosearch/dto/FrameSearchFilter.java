package com.videosearch.dto;

import java.time.Instant;
import java.util.List;

/**
 * Which frames a search may return. Only userId is required; a null (or empty) field
 * means "no filter". Dates are already turned into instants: uploadedFrom is included,
 * uploadedBefore is not (so "to 5 March" becomes "before the start of 6 March").
 *
 * @param userId         only videos owned by this user
 * @param videoIds       only these videos
 * @param tag            only videos whose tags contain this text (case ignored)
 * @param uploadedFrom   only videos uploaded at or after this moment
 * @param uploadedBefore only videos uploaded before this moment
 */
public record FrameSearchFilter(long userId, List<Long> videoIds, String tag,
        Instant uploadedFrom, Instant uploadedBefore) {

    public FrameSearchFilter {
        videoIds = videoIds == null ? List.of() : List.copyOf(videoIds);
        tag = tag == null || tag.isBlank() ? null : tag.strip();
    }

    public static FrameSearchFilter forUser(long userId) {
        return new FrameSearchFilter(userId, null, null, null, null);
    }
}
