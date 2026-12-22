package com.videosearch.dto;

import com.videosearch.entity.ProcessingJob;
import java.time.Instant;

/** A job's status and progress, as GET /api/jobs/{id} returns it. */
public record JobResponse(long id, long videoId, String status, int progressPercent,
        int chunksDone, Integer chunksTotal, int framesSampled, int framesKept,
        String errorMessage, Instant startedAt, Instant finishedAt) {

    public static JobResponse of(ProcessingJob job) {
        return new JobResponse(job.getId(), job.getVideo().getId(), job.getStatus().name(),
                job.progressPercent(), job.getChunksDone(), job.getChunksTotal(),
                job.getFramesSampled(), job.getFramesKept(), job.getErrorMessage(),
                job.getStartedAt(), job.getFinishedAt());
    }
}
