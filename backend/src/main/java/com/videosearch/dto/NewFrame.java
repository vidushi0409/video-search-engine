package com.videosearch.dto;

import java.util.Objects;

/**
 * One kept frame, as returned by the AI service, ready to be stored. Covers the time
 * range [startSec, endSec) of its video. The embedding must have exactly 768 numbers.
 */
public record NewFrame(double startSec, double endSec, String thumbnailPath, float[] embedding) {

    public static final int EMBEDDING_DIMENSIONS = 768;

    public NewFrame {
        if (!(startSec >= 0) || !(endSec > startSec)) {
            throw new IllegalArgumentException(
                    "Frame times must satisfy 0 <= start < end, got " + startSec + " to " + endSec);
        }
        if (thumbnailPath == null || thumbnailPath.isBlank()) {
            throw new IllegalArgumentException("Frame needs a thumbnail path");
        }
        Objects.requireNonNull(embedding, "embedding");
        if (embedding.length != EMBEDDING_DIMENSIONS) {
            throw new IllegalArgumentException("Embedding has " + embedding.length
                    + " numbers, expected " + EMBEDDING_DIMENSIONS);
        }
        for (float value : embedding) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("Embedding contains NaN or infinity");
            }
        }
        embedding = embedding.clone();
    }

    @Override
    public float[] embedding() {
        return embedding.clone();
    }
}
