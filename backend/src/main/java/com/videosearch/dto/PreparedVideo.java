package com.videosearch.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** POST /prepare-video: where the browser-playable copy is, how long the video is. */
public record PreparedVideo(
        @JsonProperty("playable_path") String playablePath,
        @JsonProperty("duration_sec") double durationSec,
        boolean converted) {
}
