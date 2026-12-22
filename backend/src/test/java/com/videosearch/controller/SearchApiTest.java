package com.videosearch.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.videosearch.dto.NewFrame;
import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.entity.Video;
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.repository.VideoRepository;
import com.videosearch.service.AiServiceClient;
import com.videosearch.security.JwtService;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.Login;
import com.videosearch.support.FakeAiService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

/**
 * Text search through the real web layer and database, with the fake AI service: the query
 * "axis 60" matches frames whose embedding points along axis 60 with score 1, all others 0.
 * A photo works the same way through the fake /embed-image. The minimum scores are 0.5
 * here, so only exact matches count.
 */
@SpringBootTest(properties = {"app.search.min-text-score=0.5", "app.search.min-image-score=0.5"})
@ActiveProfiles("test")
class SearchApiTest {

    private static final FakeAiService FAKE = new FakeAiService();
    private static final Path STORAGE = tempDir();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.ai-service-url", FAKE::url);
        registry.add("app.storage-dir", STORAGE::toString);
    }

    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private VideoRepository videos;
    @Autowired private FrameRepository frames;

    private User me;
    private Video cars;      // tags "cars", uploaded 1 March 2026
    private Video garden;    // tags "garden", uploaded 10 March 2026

    @BeforeEach
    void data() {
        FAKE.reset();
        me = users.save(new User("Me", "me@example.com", "x", Role.USER));
        mvc = Login.as(context, jwt, me);
        cars = videoWithFrames(me, "Street", "cars", LocalDate.of(2026, 3, 1));
        garden = videoWithFrames(me, "Garden", "garden", LocalDate.of(2026, 3, 10));
        User ben = users.save(new User("Ben", "ben@example.com", "x", Role.USER));
        videoWithFrames(ben, "Ben's street", "cars", LocalDate.of(2026, 3, 1));
    }

    @AfterEach
    void clean() {
        DatabaseCleaner.clean(jdbc);
    }

    @AfterAll
    static void stopFake() {
        FAKE.close();
    }

    /** Frames at 0, 10, ... 140 s, each pointing along the axis of its second. */
    private Video videoWithFrames(User owner, String title, String tags, LocalDate uploaded) {
        Video video = videos.save(new Video(owner, title, tags));
        jdbc.update("UPDATE videos SET uploaded_at = ? WHERE id = ?",
                Timestamp.from(uploaded.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()), video.getId());
        List<NewFrame> list = new ArrayList<>();
        for (int t = 0; t < 150; t += 10) {
            float[] e = new float[768];
            e[t] = 1;
            list.add(new NewFrame(t, t + 10, "thumbnails/" + video.getId() + "/" + String.format("%06d", t) + ".jpg", e));
        }
        frames.insertAll(video.getId(), list);
        return video;
    }

    private ResultActions search(String json) throws Exception {
        return mvc.perform(post("/api/search").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void aQueryFindsTheMatchingMomentInEachOfMyVideos() throws Exception {
        search("{\"query\": \"axis 60\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noGoodMatch").value(false))
                .andExpect(jsonPath("$.latencyMs").isNumber())
                .andExpect(jsonPath("$.clips.length()").value(2))           // not Ben's video
                .andExpect(jsonPath("$.clips[0].startSec").value(60.0))
                .andExpect(jsonPath("$.clips[0].endSec").value(70.0))
                .andExpect(jsonPath("$.clips[0].score").value(closeTo(1.0, 1e-4)))
                .andExpect(jsonPath("$.clips[0].thumbnailUrl", containsString("/api/frames/")))
                .andExpect(jsonPath("$.clips[*].videoTitle").value(org.hamcrest.Matchers.containsInAnyOrder("Street", "Garden")));
    }

    @Test
    void anAdminSearchesEveryonesVideos() throws Exception {
        User admin = users.save(new User("Admin", "admin@example.com", "x", Role.ADMIN));
        Login.as(context, jwt, admin).perform(post("/api/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\": \"axis 60\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clips[*].videoTitle").value(
                        org.hamcrest.Matchers.containsInAnyOrder("Street", "Garden", "Ben's street")));
    }

    @Test
    void nothingAboveTheMinimumScoreMeansNoGoodMatch() throws Exception {
        search("{\"query\": \"axis 5\"}")                  // no frame at 5 s
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noGoodMatch").value(true))
                .andExpect(jsonPath("$.clips.length()").value(0));
    }

    @Test
    void filtersByVideoTagAndDate() throws Exception {
        search("{\"query\": \"axis 60\", \"videoIds\": [" + garden.getId() + "]}")
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(garden.getId().intValue())));
        search("{\"query\": \"axis 60\", \"tag\": \"CAR\"}")
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(cars.getId().intValue())));
        search("{\"query\": \"axis 60\", \"fromDate\": \"2026-03-05\"}")
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(garden.getId().intValue())));
        // "to 1 March" includes the whole of 1 March (the video was uploaded at noon).
        search("{\"query\": \"axis 60\", \"toDate\": \"2026-03-01\"}")
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(cars.getId().intValue())));
        search("{\"query\": \"axis 60\", \"topK\": 1}")
                .andExpect(jsonPath("$.clips.length()").value(1));
    }

    @Test
    void searchesAreSavedInTheHistoryNewestFirst() throws Exception {
        search("{\"query\": \"axis 60\"}");
        search("{\"query\": \"  axis 5  \"}");

        mvc.perform(get("/api/search/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].queryText").value("axis 5"))
                .andExpect(jsonPath("$[0].resultCount").value(0))
                .andExpect(jsonPath("$[0].queryType").value("TEXT"))
                .andExpect(jsonPath("$[1].queryText").value("axis 60"))
                .andExpect(jsonPath("$[1].resultCount").value(2));
    }

    @Test
    void badRequestsAreRefusedWithAReason() throws Exception {
        search("{\"query\": \"   \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Type something to search for."));
        search("{\"query\": \"" + "x".repeat(501) + "\"}").andExpect(status().isBadRequest());
        search("{\"query\": \"axis 60\", \"topK\": 0}").andExpect(status().isBadRequest());
        search("{\"query\": \"axis 60\", \"fromDate\": \"2026-03-10\", \"toDate\": \"2026-03-01\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("The start date is after the end date."));
        search("{\"query\": ").andExpect(status().isBadRequest());                 // broken JSON
        mvc.perform(get("/api/no-such-thing")).andExpect(status().isNotFound());   // not a 500

        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_history", Long.class)).isZero();
    }

    @Test
    void anAiServiceProblemGives503WithTheReason() throws Exception {
        search("{\"query\": \"crash\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail", containsString("model crashed")));

        FAKE.model = FakeAiService.B32;
        search("{\"query\": \"axis 60\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail", containsString("uses model " + FakeAiService.B32)));
    }

    @Test
    void thumbnailsAreServedOnlyToTheOwner() throws Exception {
        long mine = jdbc.queryForObject(
                "SELECT id FROM frames WHERE video_id = ? AND start_sec = 60", Long.class, cars.getId());
        long bens = jdbc.queryForObject("""
                SELECT f.id FROM frames f JOIN videos v ON v.id = f.video_id
                WHERE v.title = 'Ben''s street' AND f.start_sec = 60""", Long.class);
        Path file = STORAGE.resolve("thumbnails/" + cars.getId() + "/000060.jpg");
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {(byte) 0xFF, (byte) 0xD8, 1, 2, 3});

        mvc.perform(get("/api/frames/" + mine + "/thumbnail"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Cache-Control", containsString("private")))
                .andExpect(content().bytes(new byte[] {(byte) 0xFF, (byte) 0xD8, 1, 2, 3}));
        mvc.perform(get("/api/frames/" + bens + "/thumbnail")).andExpect(status().isNotFound());
    }

    private ResultActions photoSearch(byte[] photo, String fileName, String... params) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/search/image");
        if (photo != null) {
            request.file(new MockMultipartFile("file", fileName, "image/jpeg", photo));
        }
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    private static byte[] photo(String content) {
        return content.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void aPhotoFindsTheMatchingMomentInEachOfMyVideos() throws Exception {
        photoSearch(photo("axis 60"), "C:\\photos\\street.jpg")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noGoodMatch").value(false))
                .andExpect(jsonPath("$.clips.length()").value(2))           // not Ben's video
                .andExpect(jsonPath("$.clips[0].startSec").value(60.0))
                .andExpect(jsonPath("$.clips[0].score").value(closeTo(1.0, 1e-4)))
                .andExpect(jsonPath("$.clips[*].videoTitle").value(org.hamcrest.Matchers.containsInAnyOrder("Street", "Garden")));

        mvc.perform(get("/api/search/history"))
                .andExpect(jsonPath("$[0].queryType").value("IMAGE"))
                .andExpect(jsonPath("$[0].queryText").value("street.jpg"))   // the name, not the path
                .andExpect(jsonPath("$[0].resultCount").value(2));
    }

    @Test
    void aPhotoSearchUsesTheSameFilters() throws Exception {
        photoSearch(photo("axis 60"), "a.jpg", "videoIds", garden.getId().toString())
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(garden.getId().intValue())));
        photoSearch(photo("axis 60"), "a.jpg", "tag", "car")
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(cars.getId().intValue())));
        photoSearch(photo("axis 60"), "a.jpg", "fromDate", "2026-03-05")
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(garden.getId().intValue())));
        photoSearch(photo("axis 60"), "a.jpg", "toDate", "2026-03-01")
                .andExpect(jsonPath("$.clips[*].videoId").value(org.hamcrest.Matchers.contains(cars.getId().intValue())));
        photoSearch(photo("axis 60"), "a.jpg", "topK", "1")
                .andExpect(jsonPath("$.clips.length()").value(1));
        photoSearch(photo("axis 5"), "a.jpg")
                .andExpect(jsonPath("$.noGoodMatch").value(true));
    }

    @Test
    void badPhotosAreRefusedWithAReason() throws Exception {
        photoSearch(new byte[0], "empty.jpg").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Choose a photo to search with."));
        photoSearch(null, null).andExpect(status().isBadRequest());                     // no file at all
        photoSearch(new byte[(int) AiServiceClient.MAX_PHOTO_BYTES + 1], "huge.jpg")
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.detail").value("A photo can be at most 10 MB."));
        photoSearch(photo("not a picture"), "notes.txt").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("not a picture that can be read")));
        photoSearch(photo("axis 60"), "a.jpg", "topK", "51").andExpect(status().isBadRequest());
        photoSearch(photo("axis 60"), "a.jpg", "fromDate", "5 March").andExpect(status().isBadRequest());
        photoSearch(photo("crash"), "a.jpg").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail", containsString("model crashed")));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_history", Long.class)).isZero();
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("videosearch-search-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
