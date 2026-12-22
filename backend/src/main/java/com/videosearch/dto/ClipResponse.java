package com.videosearch.dto;

/** One result clip. The thumbnail is its best frame; play the video from startSec. */
public record ClipResponse(long videoId, String videoTitle, double startSec, double endSec,
        double score, long frameId, String thumbnailUrl) {
}
