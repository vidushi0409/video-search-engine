package com.videosearch.dto;

import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Video;
import java.time.Instant;

/** One video in the library, with its processing status. */
public record VideoResponse(long id, String title, String tags, Double durationSec,
        Instant uploadedAt, Long jobId, String status, int progressPercent, int chunksDone,
        Integer chunksTotal, int framesKept, String errorMessage) {

    public static VideoResponse of(Video video, ProcessingJob job) {
        return new VideoResponse(video.getId(), video.getTitle(), video.getTags(),
                video.getDurationSec(), video.getUploadedAt(),
                job == null ? null : job.getId(),
                job == null ? null : job.getStatus().name(),
                job == null ? 0 : job.progressPercent(),
                job == null ? 0 : job.getChunksDone(),
                job == null ? null : job.getChunksTotal(),
                job == null ? 0 : job.getFramesKept(),
                job == null ? null : job.getErrorMessage());
    }
}
