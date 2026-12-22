package com.videosearch.dto;

import java.time.Instant;
import java.util.List;

/**
 * Which frames a search may return. A null (or empty) field means "no filter"; a null
 * ownerId (an ADMIN's search) means every user's videos. Dates are already turned into instants: uploadedFrom is included,
 * uploadedBefore is not (so "to 5 March" becomes "before the start of 6 March").
 *
 * @param ownerId        only videos owned by this user (null: everyone's)
 * @param videoIds       only these videos
 * @param tag            only videos whose tags contain this text (case ignored)
 * @param uploadedFrom   only videos uploaded at or after this moment
 * @param uploadedBefore only videos uploaded before this moment
 */
public record FrameSearchFilter(Long ownerId, List<Long> videoIds, String tag,
        Instant uploadedFrom, Instant uploadedBefore) {

    public FrameSearchFilter {
        videoIds = videoIds == null ? List.of() : List.copyOf(videoIds);
        tag = tag == null || tag.isBlank() ? null : tag.strip();
    }

    public static FrameSearchFilter forUser(long userId) {
        return new FrameSearchFilter(userId, null, null, null, null);
    }
}
