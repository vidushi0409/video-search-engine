package com.videosearch.dto;

/**
 * PATCH /api/videos/{id}, e.g. {"title": "Front gate", "tags": "gate,night"}. A field that is
 * left out (null) stays as it is; "tags": "" removes all tags.
 */
public record VideoUpdateRequest(String title, String tags) {
}
