package com.videosearch.service;

import com.videosearch.dto.ChunkResult;
import com.videosearch.dto.NewFrame;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.ProcessingJobRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves one processed chunk in ONE transaction (DESIGN.md 10.3): either everything below
 * happens or nothing does, so a crash never leaves half a chunk behind.
 *
 * <p>It is its own class because @Transactional only works when the method is called from
 * another class (through Spring's proxy), not when ProcessingService calls itself.
 */
@Service
public class ChunkStore {

    private final ProcessingJobRepository jobs;
    private final FrameRepository frames;

    public ChunkStore(ProcessingJobRepository jobs, FrameRepository frames) {
        this.jobs = jobs;
        this.frames = frames;
    }

    @Transactional
    public void save(long jobId, long videoId, int index, double startSec, double endSec,
            ChunkResult result) {
        ProcessingJob job = jobs.findById(jobId)
                .orElseThrow(() -> new IllegalStateException("Job " + jobId + " no longer exists"));
        if (job.getChunksDone() != index) {
            throw new IllegalStateException("Job " + jobId + " expected chunk "
                    + job.getChunksDone() + ", got chunk " + index);
        }
        List<NewFrame> newFrames = result.frames().stream().map(ChunkResult.Frame::toNewFrame).toList();
        for (NewFrame frame : newFrames) {
            // A frame outside the chunk would escape the delete below on a retry.
            if (frame.startSec() < startSec || frame.startSec() >= endSec) {
                throw new IllegalStateException("Frame at " + frame.startSec()
                        + " s is outside chunk " + startSec + "-" + endSec + " s");
            }
        }
        frames.deleteRange(videoId, startSec, endSec);     // 1. remove frames of an earlier try
        frames.insertAll(videoId, newFrames);              // 2. store the new ones
        job.setChunksDone(index + 1);                      // 3. progress and counters
        job.setFramesSampled(job.getFramesSampled() + result.framesSampled());
        job.setFramesKept(job.getFramesKept() + newFrames.size());
    }
}
