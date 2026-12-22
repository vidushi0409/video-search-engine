package com.videosearch.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.videosearch.dto.NewFrame;
import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.entity.Video;
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.ProcessingJobRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.repository.VideoRepository;
import com.videosearch.security.JwtService;
import com.videosearch.service.ProcessingService;
import com.videosearch.service.StorageService;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.Login;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

/** Rename, re-tag and delete a video (FR-8): PATCH and DELETE /api/videos/{id}. */
@SpringBootTest
@ActiveProfiles("test")
class VideoManageTest {

    private static final Path STORAGE = tempDir();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.storage-dir", STORAGE::toString);
    }

    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private VideoRepository videos;
    @Autowired private ProcessingJobRepository jobs;
    @Autowired private FrameRepository frames;
    @MockitoBean private ProcessingService processing;
    /** The real StorageService; single tests make one of its methods fail. */
    @MockitoSpyBean private StorageService storage;

    private MockMvc mvc;
    private User me;
    private Video video;
    private ProcessingJob job;

    @BeforeEach
    void data() throws IOException {
        me = users.save(new User("Me", "me@example.com", "x", Role.USER));
        mvc = Login.as(context, jwt, me);
        video = videos.save(new Video(me, "Old title", "a,b"));
        job = new ProcessingJob(video);
        job.setStatus(JobStatus.COMPLETED);
        job = jobs.save(job);
        float[] e = new float[NewFrame.EMBEDDING_DIMENSIONS];
        e[0] = 1;
        frames.insertAll(video.getId(), List.of(new NewFrame(0, 1, "thumbnails/" + video.getId() + "/000000.jpg", e)));
        Files.createDirectories(STORAGE.resolve("videos/" + video.getId()));
        Files.write(STORAGE.resolve("videos/" + video.getId() + "/original.mp4"), new byte[] {1, 2, 3});
        Files.createDirectories(STORAGE.resolve("thumbnails/" + video.getId()));
        Files.write(STORAGE.resolve("thumbnails/" + video.getId() + "/000000.jpg"), new byte[] {4, 5});
    }

    @AfterEach
    void clean() {
        DatabaseCleaner.clean(jdbc);
    }

    private ResultActions update(MockMvc as, long id, String json) throws Exception {
        return as.perform(patch("/api/videos/" + id).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void aVideoCanBeRenamedAndRetagged() throws Exception {
        update(mvc, video.getId(), "{\"title\": \"  Front gate \", \"tags\": \" gate , night,, gate \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Front gate"))
                .andExpect(jsonPath("$.tags").value("gate,night"))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        update(mvc, video.getId(), "{\"title\": \"Only the title\"}")
                .andExpect(jsonPath("$.tags").value("gate,night"));                 // left out: unchanged
        update(mvc, video.getId(), "{\"tags\": \"\"}")
                .andExpect(jsonPath("$.title").value("Only the title"))
                .andExpect(jsonPath("$.tags").doesNotExist());                       // "": all tags removed
    }

    @Test
    void badChangesAreRefused() throws Exception {
        update(mvc, video.getId(), "{\"title\": \"   \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("A title cannot be empty."));
        update(mvc, video.getId(), "{\"title\": \"" + "x".repeat(256) + "\"}").andExpect(status().isBadRequest());
        update(mvc, video.getId(), "{\"tags\": \"" + "x".repeat(256) + "\"}").andExpect(status().isBadRequest());
        assertThat(videos.findById(video.getId()).orElseThrow().getTitle()).isEqualTo("Old title");
    }

    @Test
    void deletingRemovesTheVideoItsDataAndItsFiles() throws Exception {
        mvc.perform(delete("/api/videos/" + video.getId())).andExpect(status().isNoContent());

        assertThat(videos.findById(video.getId())).isEmpty();
        assertThat(jobs.findById(job.getId())).isEmpty();
        assertThat(frames.countByVideo(video.getId())).isZero();
        assertThat(STORAGE.resolve("videos/" + video.getId())).doesNotExist();
        assertThat(STORAGE.resolve("thumbnails/" + video.getId())).doesNotExist();
        mvc.perform(delete("/api/videos/" + video.getId())).andExpect(status().isNotFound());
    }

    @Test
    void aVideoBeingProcessedCannotBeDeleted() throws Exception {
        job.setStatus(JobStatus.PROCESSING);
        jobs.save(job);

        mvc.perform(delete("/api/videos/" + video.getId())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("This video is still being processed.")));
        assertThat(videos.findById(video.getId())).isPresent();
        assertThat(STORAGE.resolve("videos/" + video.getId())).exists();
    }

    @Test
    void onlyTheOwnerOrAnAdminCanChangeOrDeleteAVideo() throws Exception {
        MockMvc ben = Login.as(context, jwt, users.save(new User("Ben", "ben@example.com", "x", Role.USER)));
        update(ben, video.getId(), "{\"title\": \"Mine now\"}").andExpect(status().isNotFound());
        ben.perform(delete("/api/videos/" + video.getId())).andExpect(status().isNotFound());
        assertThat(videos.findById(video.getId()).orElseThrow().getTitle()).isEqualTo("Old title");

        MockMvc admin = Login.as(context, jwt, users.save(new User("Admin", "admin@example.com", "x", Role.ADMIN)));
        update(admin, video.getId(), "{\"title\": \"Renamed by admin\"}").andExpect(status().isOk());
        admin.perform(delete("/api/videos/" + video.getId())).andExpect(status().isNoContent());
    }

    @Test
    void aFolderThatCannotBeDeletedDoesNotUndoTheDelete() throws Exception {
        // E.g. Windows keeps a file locked while a browser still streams it.
        doThrow(new UncheckedIOException(new IOException("The file is in use")))
                .when(storage).deleteFolder("videos/" + video.getId());

        mvc.perform(delete("/api/videos/" + video.getId())).andExpect(status().isNoContent());

        assertThat(videos.findById(video.getId())).isEmpty();
        assertThat(frames.countByVideo(video.getId())).isZero();
        assertThat(STORAGE.resolve("thumbnails/" + video.getId())).doesNotExist();   // the other folder still goes
        assertThat(STORAGE.resolve("videos/" + video.getId())).exists();            // left behind, and logged
    }

    @Test
    void aVideoWhoseFileIsGoneAnswers404() throws Exception {
        video.setPlayablePath("videos/" + video.getId() + "/playable.mp4");          // never written
        videos.save(video);

        mvc.perform(get("/api/videos/" + video.getId() + "/stream")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("The video file is missing."));
    }

    @Test
    void anUnexpectedErrorAnswers500WithoutInternalDetails() throws Exception {
        video.setPlayablePath("videos/" + video.getId() + "/original.mp4");
        videos.save(video);
        doThrow(new IllegalStateException("secret: D:\\private\\layout")).when(storage).resolve(anyString());

        mvc.perform(get("/api/videos/" + video.getId() + "/stream")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("Something went wrong on the server."))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret"))));
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("videosearch-manage-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
