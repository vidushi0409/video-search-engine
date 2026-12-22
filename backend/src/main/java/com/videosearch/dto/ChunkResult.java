package com.videosearch.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** POST /process-chunk: the kept frames of one chunk, with their embeddings. */
public record ChunkResult(
        @JsonProperty("frames_sampled") int framesSampled,
        @JsonProperty("frames_kept") int framesKept,
        List<Frame> frames) {

    public ChunkResult {
        frames = frames == null ? List.of() : List.copyOf(frames);
    }

    /** One kept frame as the AI service sends it. */
    public record Frame(
            @JsonProperty("start_sec") double startSec,
            @JsonProperty("end_sec") double endSec,
            @JsonProperty("thumbnail_path") String thumbnailPath,
            float[] embedding) {

        /** Checked copy for the database (768 numbers, valid times, a thumbnail). */
        public NewFrame toNewFrame() {
            return new NewFrame(startSec, endSec, thumbnailPath, embedding);
        }
    }
}
