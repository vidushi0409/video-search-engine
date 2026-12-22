package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.entity.Video;
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.ProcessingJobRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.repository.VideoRepository;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.FakeAiService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The whole worker against the real test database and a fake AI service. Jobs are run on
 * the test's own thread (run, not process), so each test can check the result right after.
 */
@SpringBootTest
@ActiveProfiles("test")
class ProcessingServiceTest {

    private static final FakeAiService FAKE = new FakeAiService();
    private static final Path STORAGE = tempDir();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.ai-service-url", FAKE::url);
        registry.add("app.storage-dir", STORAGE::toString);
    }

    @Autowired private ProcessingService processing;
    @Autowired private UserRepository users;
    @Autowired private VideoRepository videos;
    @Autowired private ProcessingJobRepository jobs;
    @Autowired private FrameRepository frames;
    @Autowired private JdbcTemplate jdbc;

    private long videoId;
    private long jobId;

    @BeforeEach
    void createQueuedJob() {
        FAKE.reset();
        User user = users.save(new User("Asha", "asha@example.com", "x", Role.USER));
        Video video = new Video(user, "Sample", null);
        video.setOriginalPath("videos/1/original.mp4");
        video = videos.save(video);
        videoId = video.getId();
        jobId = jobs.save(new ProcessingJob(video)).getId();
    }

    @AfterEach
    void clean() {
        DatabaseCleaner.clean(jdbc);
    }

    @AfterAll
    static void stopFake() {
        FAKE.close();
    }

    private ProcessingJob job() {
        return jobs.findById(jobId).orElseThrow();
    }

    @Test
    void processesAVideoChunkByChunkUntilCompleted() {
        processing.run(jobId);

        ProcessingJob job = job();
        assertThat(job.getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(job.getChunksTotal()).isEqualTo(3);
        assertThat(job.getChunksDone()).isEqualTo(3);
        assertThat(job.progressPercent()).isEqualTo(100);
        assertThat(job.getFramesSampled()).isEqualTo(150);
        assertThat(job.getFramesKept()).isEqualTo(15);
        assertThat(job.getStartedAt()).isNotNull();
        assertThat(job.getFinishedAt()).isAfterOrEqualTo(job.getStartedAt());
        assertThat(job.getErrorMessage()).isNull();
        assertThat(FAKE.chunkStarts).containsExactly(0.0, 60.0, 120.0);
        assertThat(frames.countByVideo(videoId)).isEqualTo(15);
        Video video = videos.findById(videoId).orElseThrow();
        assertThat(video.getDurationSec()).isEqualTo(150.0);
        assertThat(video.getPlayablePath()).isEqualTo("videos/1/original.mp4");
    }

    @Test
    void aDifferentModelStopsTheJobBeforeAnythingIsStored() {
        FAKE.model = FakeAiService.B32;

        processing.run(jobId);

        ProcessingJob job = job();
        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(job.getErrorMessage())
                .contains("uses model " + FakeAiService.B32)
                .contains("holds embeddings from " + FakeAiService.B16);
        assertThat(FAKE.prepareCalls).hasValue(0);
        assertThat(FAKE.chunkStarts).isEmpty();
        assertThat(frames.countByVideo(videoId)).isZero();
    }

    @Test
    void aModelSwitchInTheMiddleIsCaughtAtTheNextChunk() {
        FAKE.switchToB32AfterChunks = 1;

        processing.run(jobId);

        ProcessingJob job = job();
        assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(job.getErrorMessage()).contains(FakeAiService.B32);
        assertThat(job.getChunksDone()).isEqualTo(1);
        assertThat(FAKE.chunkStarts).containsExactly(0.0);
        assertThat(frames.countByVideo(videoId)).isEqualTo(6);     // only B/16 frames stored
    }

    @Test
    void aFailedChunkStopsTheJobAndARerunContinuesFromThere() {
        FAKE.failChunkAt = 60.0;

        processing.run(jobId);

        ProcessingJob failed = job();
        assertThat(failed.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(failed.getErrorMessage()).contains("ffmpeg failed: decoder broke at 60 s");
        assertThat(failed.getChunksDone()).isEqualTo(1);
        assertThat(failed.getFinishedAt()).isNotNull();
        assertThat(frames.countByVideo(videoId)).isEqualTo(6);

        // What a retry will do (step 2.4): queue the job again, then run it.
        FAKE.failChunkAt = null;
        FAKE.chunkStarts.clear();
        failed.setStatus(JobStatus.QUEUED);
        jobs.save(failed);

        processing.run(jobId);

        ProcessingJob done = job();
        assertThat(done.getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(done.getErrorMessage()).isNull();
        assertThat(FAKE.chunkStarts).containsExactly(60.0, 120.0);   // chunk 0 was not redone
        assertThat(FAKE.prepareCalls).hasValue(1);                    // nor was the preparation
        assertThat(frames.countByVideo(videoId)).isEqualTo(15);       // no duplicates
        assertThat(done.getFramesSampled()).isEqualTo(150);           // nothing counted twice
        assertThat(done.getFramesKept()).isEqualTo(15);
    }

    @Test
    void aJobInterruptedByACrashContinuesFromItsLastSavedChunk() {
        // State after Spring Boot was killed during chunk 2: chunk 1 saved, job still PROCESSING.
        FAKE.switchToB32AfterChunks = 1;
        processing.run(jobId);                               // stops after chunk 1
        ProcessingJob crashed = job();
        crashed.setStatus(JobStatus.PROCESSING);
        crashed.setErrorMessage(null);
        jobs.save(crashed);
        FAKE.reset();

        processing.run(jobId);                               // what JobRecovery starts

        assertThat(job().getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(FAKE.chunkStarts).containsExactly(60.0, 120.0);
        assertThat(frames.countByVideo(videoId)).isEqualTo(15);
    }

    @Test
    void framesLeftFromAnUnfinishedChunkAreReplacedNotDuplicated() {
        // Safety net: even if frames of chunk 2 were somehow stored without chunks_done moving,
        // redoing chunk 2 deletes them first.
        FAKE.switchToB32AfterChunks = 1;
        processing.run(jobId);
        float[] stray = new float[768];
        stray[0] = 1;
        frames.insertAll(videoId, java.util.List.of(
                new com.videosearch.dto.NewFrame(60, 70, "thumbnails/1/000060.jpg", stray),
                new com.videosearch.dto.NewFrame(75, 80, "thumbnails/1/000075.jpg", stray)));
        ProcessingJob job = job();
        job.setStatus(JobStatus.QUEUED);
        jobs.save(job);
        FAKE.reset();

        processing.run(jobId);

        assertThat(job().getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(frames.countByVideo(videoId)).isEqualTo(15);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM frames WHERE video_id = ? AND start_sec = 75", Long.class, videoId))
                .isZero();
    }

    @Test
    void aCompletedJobIsNotProcessedAgain() {
        processing.run(jobId);
        FAKE.chunkStarts.clear();

        processing.run(jobId);

        assertThat(FAKE.chunkStarts).isEmpty();
        assertThat(job().getStatus()).isEqualTo(JobStatus.COMPLETED);
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("videosearch-processing-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
