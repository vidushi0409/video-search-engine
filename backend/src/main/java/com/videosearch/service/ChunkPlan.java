package com.videosearch.service;

/**
 * How a video is cut into chunks. A 150 s video with 60 s chunks gives [0,60) [60,120)
 * [120,150]. A leftover of 1 s or less joins the chunk before it (120.4 s gives two chunks,
 * not a third of 0.4 s with no frame in it), so the last chunk can be up to 1 s longer.
 */
public record ChunkPlan(double durationSec, int chunkSeconds) {

    /** Leftovers this short are added to the previous chunk instead of forming their own. */
    static final double MERGE_TAIL_SEC = 1.0;

    public ChunkPlan {
        if (!(durationSec > 0) || Double.isInfinite(durationSec)) {
            throw new IllegalArgumentException("The video has no usable length: " + durationSec + " s");
        }
        if (chunkSeconds < 1) {
            throw new IllegalArgumentException("chunkSeconds must be at least 1");
        }
    }

    public int count() {
        return Math.max(1, (int) Math.ceil((durationSec - MERGE_TAIL_SEC) / chunkSeconds));
    }

    public double start(int index) {
        check(index);
        return (double) index * chunkSeconds;
    }

    public double end(int index) {
        check(index);
        return index == count() - 1 ? durationSec : (double) (index + 1) * chunkSeconds;
    }

    private void check(int index) {
        if (index < 0 || index >= count()) {
            throw new IndexOutOfBoundsException("Chunk " + index + " of " + count());
        }
    }
}
