package com.videosearch.dto;

/** One frame found by a similarity search. score = cosine similarity (1 = same direction). */
public record FrameMatch(long frameId, long videoId, String videoTitle, double startSec,
        double endSec, String thumbnailPath, double score) {
}
