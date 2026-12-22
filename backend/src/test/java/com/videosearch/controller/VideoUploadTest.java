package com.videosearch.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.repository.UserRepository;
import com.videosearch.security.JwtService;
import com.videosearch.service.ProcessingService;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.Login;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/**
 * Uploads through the real web layer, database and a temporary storage folder. The worker is
 * replaced by a mock, so these tests only check that it is handed the job.
 */
@SpringBootTest(properties = "app.max-upload-bytes=4096")
@ActiveProfiles("test")
class VideoUploadTest {

    private static final Path STORAGE = tempDir();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.storage-dir", STORAGE::toString);
    }

    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private UserRepository users;
    private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private ProcessingService processing;

    @BeforeEach
    void login() {
        mvc = Login.as(context, jwt, users.save(new User("Me", "me@example.com", "x", Role.USER)));
    }

    @AfterEach
    void clean() throws IOException {
        DatabaseCleaner.clean(jdbc);
        Path videosDir = STORAGE.resolve("videos");
        if (Files.exists(videosDir)) {
            try (var paths = Files.walk(videosDir)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    /** Bytes that start like a real MP4 file ("ftyp" box). */
    private static byte[] mp4(int size) {
        byte[] bytes = new byte[size];
        System.arraycopy("ftypisom".getBytes(StandardCharsets.ISO_8859_1), 0, bytes, 4, 8);
        bytes[size - 1] = 42;
        return bytes;
    }

    @Test
    void anUploadIsStoredAndItsJobQueued() throws Exception {
        byte[] content = mp4(1000);

        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "gate.MP4", "video/mp4", content))
                        .param("title", " Gate camera ")
                        .param("tags", " car, gate "))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/videos/")))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT v.id, v.title, v.tags, v.original_path, j.id AS job_id, j.status, u.email
                FROM videos v JOIN processing_jobs j ON j.video_id = v.id JOIN users u ON u.id = v.owner_id
                """);
        long videoId = ((Number) row.get("id")).longValue();
        assertThat(row.get("title")).isEqualTo("Gate camera");
        assertThat(row.get("tags")).isEqualTo("car,gate");
        assertThat(row.get("original_path")).isEqualTo("videos/" + videoId + "/original.mp4");
        assertThat(row.get("status")).isEqualTo("QUEUED");
        assertThat(row.get("email")).isEqualTo("me@example.com");       // the logged-in user owns it
        Path stored = STORAGE.resolve("videos/" + videoId + "/original.mp4");
        assertThat(Files.readAllBytes(stored)).isEqualTo(content);
        // Handed to the worker after the upload transaction committed.
        verify(processing, timeout(2000)).process(((Number) row.get("job_id")).longValue());
    }

    @Test
    void theFileNameIsUsedWhenThereIsNoTitle() throws Exception {
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "holiday.mov", "video/quicktime", mp4(500))))
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("SELECT title FROM videos", String.class)).isEqualTo("holiday");
    }

    @Test
    void anUnsupportedFileTypeIsRefused() throws Exception {
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "notes.txt", "text/plain", "hi".getBytes())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Only MP4, MOV, AVI and MKV videos can be uploaded."));

        assertNothingStored();
    }

    @Test
    void aRenamedNonVideoIsRefused() throws Exception {
        byte[] text = "this is just text pretending to be a video".getBytes(StandardCharsets.UTF_8);
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "fake.mp4", "video/mp4", text)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("This file does not look like a MP4 video."));

        assertNothingStored();
    }

    @Test
    void anEmptyFileIsRefused() throws Exception {
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "empty.mp4", "video/mp4", new byte[0])))
                .andExpect(status().isBadRequest());

        assertNothingStored();
    }

    @Test
    void aMissingFileIsRefused() throws Exception {
        mvc.perform(multipart("/api/videos").param("title", "no file"))
                .andExpect(status().isBadRequest());

        assertNothingStored();
    }

    @Test
    void aFileOverTheLimitIsRefused() throws Exception {
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "big.mp4", "video/mp4", mp4(5000))))
                .andExpect(status().isContentTooLarge());

        assertNothingStored();
    }

    @Test
    void theLibraryListsUploadsWithTheirStatus() throws Exception {
        mvc.perform(multipart("/api/videos")
                .file(new MockMultipartFile("file", "a.mp4", "video/mp4", mp4(500))).param("title", "First"));
        mvc.perform(multipart("/api/videos")
                .file(new MockMultipartFile("file", "b.mp4", "video/mp4", mp4(500))).param("title", "Second"));

        mvc.perform(get("/api/videos"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].title").value("Second"))
                .andExpect(jsonPath("$[0].status").value("QUEUED"))
                .andExpect(jsonPath("$[0].progressPercent").value(0));
    }

    private void assertNothingStored() throws IOException {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos", Long.class)).isZero();
        Path videosDir = STORAGE.resolve("videos");
        if (Files.exists(videosDir)) {
            try (var files = Files.list(videosDir)) {
                assertThat(files).isEmpty();
            }
        }
        verify(processing, never()).process(anyLong());
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("videosearch-upload-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
