package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.ChunkResult;
import com.videosearch.dto.PreparedVideo;
import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Video;
import com.videosearch.exception.AiServiceException;
import com.videosearch.repository.ProcessingJobRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The worker's decisions on their own: which chunks it asks for, when it checks the model, what
 * it writes into the job. Python, the database and the chunk store are Mockito mocks.
 * (ProcessingServiceTest runs the worker against the real database and a fake AI service.)
 */
@ExtendWith(MockitoExtension.class)
class ProcessingServiceUnitTest {

    private static final long JOB = 5;
    private static final long VIDEO = 12;

    @Mock private ProcessingJobRepository jobs;
    @Mock private AiServiceClient ai;
    @Mock private ChunkStore chunkStore;
    @Mock private ModelGuard modelGuard;
    @Mock private PlatformTransactionManager transactions;   // TransactionTemplate works with a mock
    private ProcessingService worker;
    private Video video;
    private ProcessingJob job;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties("../storage", "http://127.0.0.1:8000", "m", 60, 1L << 30,
                new AppProperties.Search(0, 0, 0.03, 3, 30), new AppProperties.Jwt("", 120, false));
        worker = new ProcessingService(jobs, ai, chunkStore, modelGuard, props, transactions);
        video = new Video(null, "Garden", null);
        ReflectionTestUtils.setField(video, "id", VIDEO);
        video.setOriginalPath("videos/12/original.mov");
        job = new ProcessingJob(video);
        ReflectionTestUtils.setField(job, "id", JOB);
        job.setStatus(JobStatus.QUEUED);
    }

    private static ChunkResult kept(int frames) {
        return new ChunkResult(60, frames, List.of());
    }

    @Test
    void aNewVideoIsPreparedThenProcessedChunkByChunk() {
        when(jobs.findById(JOB)).thenReturn(Optional.of(job));
        when(ai.prepareVideo("videos/12/original.mov"))
                .thenReturn(new PreparedVideo("videos/12/playable.mp4", 150.0, true));
        when(ai.processChunk(eq(VIDEO), eq("videos/12/playable.mp4"), anyDouble(), anyDouble())).thenReturn(kept(8));

        worker.run(JOB);

        verify(ai).processChunk(VIDEO, "videos/12/playable.mp4", 0, 60);
        verify(ai).processChunk(VIDEO, "videos/12/playable.mp4", 60, 120);
        verify(ai).processChunk(VIDEO, "videos/12/playable.mp4", 120, 150);   // the last chunk is shorter
        verify(chunkStore).save(eq(JOB), eq(VIDEO), eq(2), eq(120.0), eq(150.0), any());
        verify(modelGuard, times(4)).check();          // once at the start, then before every chunk
        assertThat(job.getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(job.getChunksTotal()).isEqualTo(3);
        assertThat(video.getPlayablePath()).isEqualTo("videos/12/playable.mp4");
        assertThat(job.getStartedAt()).isNotNull();
        assertThat(job.getFinishedAt()).isNotNull();
    }

    @Test
    void aRetryStartsAtTheFirstUnfinishedChunkAndDoesNotPrepareAgain() {
        video.setPlayablePath("videos/12/playable.mp4");
        video.setDurationSec(150.0);
        job.setChunksTotal(3);
        job.setChunksDone(2);
        when(jobs.findById(JOB)).thenReturn(Optional.of(job));
        when(ai.processChunk(anyLong(), anyString(), anyDouble(), anyDouble())).thenReturn(kept(22));

        worker.run(JOB);

        verify(ai, never()).prepareVideo(any());
        verify(ai, times(1)).processChunk(VIDEO, "videos/12/playable.mp4", 120, 150);
        verify(chunkStore, times(1)).save(anyLong(), anyLong(), anyInt(), anyDouble(), anyDouble(), any());
        assertThat(job.getStatus()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void aJobDeletedOrFinishedMeanwhileIsLeftAlone() {
        when(jobs.findById(JOB)).thenReturn(Optional.empty());
        worker.run(JOB);

        job.setStatus(JobStatus.FAILED);
        when(jobs.findById(JOB)).thenReturn(Optional.of(job));
        worker.run(JOB);

        verifyNoInteractions(ai, chunkStore, modelGuard);
        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
    }

    @Test
    void aFailureStopsTheJobWithTheReasonAndKeepsTheSavedChunks() {
        video.setPlayablePath("videos/12/playable.mp4");
        video.setDurationSec(150.0);
        job.setChunksDone(1);
        when(jobs.findById(JOB)).thenReturn(Optional.of(job));
        when(ai.processChunk(anyLong(), anyString(), anyDouble(), anyDouble()))
                .thenThrow(new AiServiceException("The AI service refused process-chunk (HTTP 422): ffmpeg failed"));

        worker.run(JOB);

        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(job.getErrorMessage()).isEqualTo("The AI service refused process-chunk (HTTP 422): ffmpeg failed");
        assertThat(job.getChunksDone()).isEqualTo(1);           // a retry continues from chunk 1
        verifyNoInteractions(chunkStore);
    }

    @Test
    void aWrongModelStopsTheJobBeforePythonIsAskedAnything() {
        when(jobs.findById(JOB)).thenReturn(Optional.of(job));
        doThrow(new AiServiceException("The AI service uses another model")).when(modelGuard).check();

        worker.run(JOB);

        verifyNoInteractions(ai, chunkStore);
        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
    }

    @Test
    void aVeryLongErrorIsShortenedAndOneWithoutTextIsNamed() {
        when(jobs.findById(JOB)).thenReturn(Optional.of(job));
        when(ai.prepareVideo(any())).thenThrow(new AiServiceException("x".repeat(5000)));

        worker.run(JOB);
        assertThat(job.getErrorMessage()).hasSize(2003).endsWith("...");

        job.setStatus(JobStatus.QUEUED);
        doThrow(new IllegalStateException()).when(ai).prepareVideo(any());   // when() would call the old stub
        worker.run(JOB);
        assertThat(job.getErrorMessage()).isEqualTo("IllegalStateException");
    }
}
