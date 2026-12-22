package com.videosearch.dto;

/** POST /embed-text (and later /embed-image): one embedding and its size. */
public record Embedding(float[] embedding, int dim) {
}
