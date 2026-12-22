package com.videosearch.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.entity.Video;
import com.videosearch.repository.ProcessingJobRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.repository.VideoRepository;
import com.videosearch.service.JobRecovery;
import com.videosearch.service.ProcessingService;
import com.videosearch.security.JwtService;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.Login;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/** Job status, retry, video detail, streaming and start-up recovery. The worker is a mock. */
@SpringBootTest
@ActiveProfiles("test")
class JobApiTest {

    private static final Path STORAGE = tempDir();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.storage-dir", STORAGE::toString);
    }

    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private VideoRepository videos;
    @Autowired private ProcessingJobRepository jobs;
    @Autowired private JobRecovery recovery;
    @MockitoBean private ProcessingService processing;

    private User me;
    private User someoneElse;

    @BeforeEach
    void users() {
        clearInvocations(processing);
        me = users.save(new User("Me", "me@example.com", "x", Role.USER));
        mvc = Login.as(context, jwt, me);
        someoneElse = users.save(new User("Ben", "ben@example.com", "x", Role.USER));
    }

    @AfterEach
    void clean() {
        DatabaseCleaner.clean(jdbc);
    }

    private ProcessingJob job(User owner, JobStatus status, String playablePath) {
        Video video = new Video(owner, "Clip", null);
        video.setOriginalPath("videos/x/original.mov");
        video.setPlayablePath(playablePath);
        video = videos.save(video);
        ProcessingJob job = new ProcessingJob(video);
        job.setStatus(status);
        job.setChunksTotal(3);
        job.setChunksDone(1);
        job.setFramesSampled(60);
        job.setFramesKept(8);
        if (status == JobStatus.FAILED) {
            job.setErrorMessage("The AI service at http://127.0.0.1:8000 is not reachable. Is it running?");
        }
        return jobs.save(job);
    }

    @Test
    void jobStatusShowsTheProgress() throws Exception {
        ProcessingJob job = job(me, JobStatus.PROCESSING, null);

        mvc.perform(get("/api/jobs/" + job.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andExpect(jsonPath("$.progressPercent").value(33))
                .andExpect(jsonPath("$.chunksDone").value(1))
                .andExpect(jsonPath("$.chunksTotal").value(3))
                .andExpect(jsonPath("$.framesKept").value(8))
                .andExpect(jsonPath("$.videoId").value(job.getVideo().getId()));
    }

    @Test
    void anotherUsersJobIsNotFound() throws Exception {
        ProcessingJob bens = job(someoneElse, JobStatus.FAILED, null);

        mvc.perform(get("/api/jobs/" + bens.getId())).andExpect(status().isNotFound());
        mvc.perform(post("/api/jobs/" + bens.getId() + "/retry")).andExpect(status().isNotFound());
        mvc.perform(get("/api/jobs/999999")).andExpect(status().isNotFound());

        assertThat(jobs.findById(bens.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.FAILED);
        verify(processing, never()).process(anyLong());
    }

    @Test
    void aFailedJobCanBeRetriedAndKeepsItsProgress() throws Exception {
        ProcessingJob failed = job(me, JobStatus.FAILED, null);

        mvc.perform(post("/api/jobs/" + failed.getId() + "/retry"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.errorMessage").doesNotExist())
                .andExpect(jsonPath("$.chunksDone").value(1));     // continues from chunk 1

        ProcessingJob after = jobs.findById(failed.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(JobStatus.QUEUED);
        assertThat(after.getErrorMessage()).isNull();
        verify(processing, timeout(2000)).process(failed.getId());
    }

    @Test
    void onlyAFailedJobCanBeRetried() throws Exception {
        for (JobStatus status : new JobStatus[] {JobStatus.QUEUED, JobStatus.PROCESSING, JobStatus.COMPLETED}) {
            ProcessingJob job = job(me, status, null);
            mvc.perform(post("/api/jobs/" + job.getId() + "/retry"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(
                            "Only a failed job can be retried; this one is " + status + "."));
        }
        verify(processing, never()).process(anyLong());
    }

    @Test
    void videoDetailIsOnlyForTheOwner() throws Exception {
        ProcessingJob mine = job(me, JobStatus.PROCESSING, null);
        ProcessingJob bens = job(someoneElse, JobStatus.PROCESSING, null);

        mvc.perform(get("/api/videos/" + mine.getVideo().getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andExpect(jsonPath("$.jobId").value(mine.getId()));
        mvc.perform(get("/api/videos/" + bens.getVideo().getId())).andExpect(status().isNotFound());
    }

    @Test
    void aVideoStreamsWholeOrInParts() throws Exception {
        byte[] bytes = new byte[1000];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        Path file = STORAGE.resolve("videos/7/playable.mp4");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        long id = job(me, JobStatus.COMPLETED, "videos/7/playable.mp4").getVideo().getId();

        mvc.perform(get("/api/videos/" + id + "/stream"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "video/mp4"))
                .andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(content().bytes(bytes));
        // What a browser asks for when the user jumps into the middle of the video.
        byte[] part = new byte[100];
        System.arraycopy(bytes, 500, part, 0, 100);
        mvc.perform(get("/api/videos/" + id + "/stream").header("Range", "bytes=500-599"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 500-599/1000"))
                .andExpect(content().bytes(part));
    }

    @Test
    void aVideoThatIsNotPreparedCannotBePlayedYet() throws Exception {
        long notReady = job(me, JobStatus.QUEUED, null).getVideo().getId();
        long bens = job(someoneElse, JobStatus.COMPLETED, "videos/7/playable.mp4").getVideo().getId();

        mvc.perform(get("/api/videos/" + notReady + "/stream"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("The video is still being prepared."));
        mvc.perform(get("/api/videos/" + bens + "/stream")).andExpect(status().isNotFound());
    }

    @Test
    void startUpRecoveryQueuesUnfinishedJobsOnly() {
        ProcessingJob queued = job(me, JobStatus.QUEUED, null);
        ProcessingJob interrupted = job(me, JobStatus.PROCESSING, null);
        ProcessingJob failed = job(me, JobStatus.FAILED, null);
        ProcessingJob completed = job(me, JobStatus.COMPLETED, null);

        recovery.recoverUnfinishedJobs();      // what happens when the application starts

        InOrder order = inOrder(processing);
        order.verify(processing).process(queued.getId());
        order.verify(processing).process(interrupted.getId());
        verify(processing, never()).process(failed.getId());
        verify(processing, never()).process(completed.getId());
        assertThat(jobs.findById(interrupted.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.QUEUED);
        assertThat(jobs.findById(interrupted.getId()).orElseThrow().getChunksDone()).isEqualTo(1);
        assertThat(jobs.findById(failed.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.FAILED);
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("videosearch-job-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
