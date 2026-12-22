package com.videosearch.service;

import com.videosearch.config.AppProperties;
import com.videosearch.config.AsyncConfig;
import com.videosearch.dto.AiHealth;
import com.videosearch.dto.ChunkResult;
import com.videosearch.dto.NewFrame;
import com.videosearch.dto.PreparedVideo;
import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Video;
import com.videosearch.exception.AiServiceException;
import com.videosearch.repository.ProcessingJobRepository;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The background worker (DESIGN.md 10.3): prepares a video, then processes it chunk after
 * chunk, starting from chunks_done, so a retry or restart continues where it stopped.
 *
 * <p>There is no transaction around the whole job: a job takes minutes and mostly waits for
 * Python. Each database change is its own short transaction (TransactionTemplate here,
 * ChunkStore for a chunk).
 */
@Service
public class ProcessingService {

    private static final Logger log = LoggerFactory.getLogger(ProcessingService.class);
    private static final int MAX_ERROR_LENGTH = 2000;

    private final ProcessingJobRepository jobs;
    private final AiServiceClient ai;
    private final ChunkStore chunkStore;
    private final AppProperties props;
    private final TransactionTemplate tx;

    public ProcessingService(ProcessingJobRepository jobs, AiServiceClient ai, ChunkStore chunkStore,
            AppProperties props, PlatformTransactionManager transactionManager) {
        this.jobs = jobs;
        this.ai = ai;
        this.chunkStore = chunkStore;
        this.props = props;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Queues the job on the single worker thread and returns at once. */
    @Async(AsyncConfig.PROCESSING_EXECUTOR)
    public void process(long jobId) {
        run(jobId);
    }

    /** Does the whole job on the calling thread (the worker, or a test). */
    public void run(long jobId) {
        Work work = tx.execute(status -> start(jobId));
        if (work == null) {
            return;
        }
        log.info("Job {}: processing video {} from chunk {}", jobId, work.videoId, work.chunksDone);
        try {
            checkModel();
            if (work.playablePath == null || work.durationSec == null) {
                work = prepare(jobId, work);
            }
            ChunkPlan plan = new ChunkPlan(work.durationSec, props.chunkSeconds());
            for (int i = work.chunksDone; i < plan.count(); i++) {
                checkModel();           // the AI service may have been restarted with another model
                double start = plan.start(i);
                double end = plan.end(i);
                ChunkResult result = ai.processChunk(work.videoId, work.playablePath, start, end);
                chunkStore.save(jobId, work.videoId, i, start, end, result);
                log.info("Job {}: chunk {}/{} done ({} of {} frames kept)", jobId, i + 1,
                        plan.count(), result.framesKept(), result.framesSampled());
            }
            tx.executeWithoutResult(status -> finish(jobId));
            log.info("Job {}: COMPLETED", jobId);
        } catch (RuntimeException e) {
            log.warn("Job {}: FAILED: {}", jobId, e.getMessage());
            tx.executeWithoutResult(status -> fail(jobId, e));
        }
    }

    /** What the worker needs to know, read in one short transaction. */
    private record Work(long videoId, String originalPath, String playablePath, Double durationSec,
            int chunksDone) {
    }

    private Work start(long jobId) {
        ProcessingJob job = jobs.findById(jobId).orElse(null);
        if (job == null || job.getStatus() == JobStatus.COMPLETED || job.getStatus() == JobStatus.FAILED) {
            log.info("Job {}: nothing to do ({})", jobId, job == null ? "deleted" : job.getStatus());
            return null;
        }
        job.setStatus(JobStatus.PROCESSING);
        job.setErrorMessage(null);
        job.setFinishedAt(null);
        if (job.getStartedAt() == null) {
            job.setStartedAt(Instant.now());
        }
        Video video = job.getVideo();
        return new Work(video.getId(), video.getOriginalPath(), video.getPlayablePath(),
                video.getDurationSec(), job.getChunksDone());
    }

    private Work prepare(long jobId, Work work) {
        PreparedVideo prepared = ai.prepareVideo(work.originalPath);
        ChunkPlan plan = new ChunkPlan(prepared.durationSec(), props.chunkSeconds());
        tx.executeWithoutResult(status -> {
            ProcessingJob job = jobs.findById(jobId).orElseThrow();
            job.getVideo().setPlayablePath(prepared.playablePath());
            job.getVideo().setDurationSec(prepared.durationSec());
            job.setChunksTotal(plan.count());
        });
        log.info("Job {}: {} s, {} chunks, converted: {}", jobId, prepared.durationSec(),
                plan.count(), prepared.converted());
        return new Work(work.videoId, work.originalPath, prepared.playablePath(),
                prepared.durationSec(), work.chunksDone);
    }

    /**
     * Stops the job if the AI service runs another model than the one this database holds:
     * embeddings of two models cannot be compared, even when both have 768 numbers.
     */
    void checkModel() {
        AiHealth health = ai.health();
        String expected = props.embeddingModel();
        if (!expected.equals(health.model())) {
            throw new AiServiceException("The AI service uses model " + health.model()
                    + ", but this database holds embeddings from " + expected
                    + ". Embeddings of two models cannot be mixed: start the AI service with "
                    + expected + ", or change app.embedding-model and process every video again.");
        }
        if (health.embedDim() != NewFrame.EMBEDDING_DIMENSIONS) {
            throw new AiServiceException("The AI service makes embeddings of " + health.embedDim()
                    + " numbers; the database expects " + NewFrame.EMBEDDING_DIMENSIONS + ".");
        }
    }

    private void finish(long jobId) {
        jobs.findById(jobId).ifPresent(job -> {
            job.setStatus(JobStatus.COMPLETED);
            job.setFinishedAt(Instant.now());
        });
    }

    private void fail(long jobId, RuntimeException e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        String trimmed = message.length() > MAX_ERROR_LENGTH
                ? message.substring(0, MAX_ERROR_LENGTH) + "..." : message;
        jobs.findById(jobId).ifPresent(job -> {
            job.setStatus(JobStatus.FAILED);
            job.setErrorMessage(trimmed);
            job.setFinishedAt(Instant.now());
        });
    }
}
