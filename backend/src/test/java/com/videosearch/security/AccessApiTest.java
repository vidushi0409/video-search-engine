package com.videosearch.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.NewFrame;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.entity.Video;
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.ProcessingJobRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.repository.VideoRepository;
import com.videosearch.service.ProcessingService;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.Login;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.web.context.WebApplicationContext;

/**
 * Who may do what (DESIGN.md 12, "Java web"): 401 without a valid login, 403 without a CSRF
 * token or the right role, and an ADMIN sees every user's videos while a USER sees only theirs.
 */
@SpringBootTest
@ActiveProfiles("test")
class AccessApiTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private VideoRepository videos;
    @Autowired private ProcessingJobRepository jobs;
    @Autowired private FrameRepository frames;
    @Autowired private JwtService jwt;
    @Autowired private AppProperties props;
    @MockitoBean private ProcessingService processing;     // retry must not start real work

    private MockMvc mvc;
    private User asha;
    private User admin;
    private Video ashasVideo;
    private ProcessingJob ashasJob;
    private long ashasFrame;

    @BeforeEach
    void data() {
        mvc = Login.anonymous(context);
        asha = users.save(new User("Asha", "asha@example.com", "x", Role.USER));
        admin = users.save(new User("Admin", "admin@example.com", "x", Role.ADMIN));
        ashasVideo = videos.save(new Video(asha, "Asha's garden", "garden"));
        ashasJob = jobs.save(new ProcessingJob(ashasVideo));
        float[] e = new float[NewFrame.EMBEDDING_DIMENSIONS];
        e[0] = 1;
        frames.insertAll(ashasVideo.getId(), List.of(new NewFrame(0, 1, "thumbnails/x/000000.jpg", e)));
        ashasFrame = jdbc.queryForObject("SELECT id FROM frames WHERE video_id = ?", Long.class, ashasVideo.getId());
    }

    @AfterEach
    void clean() {
        DatabaseCleaner.clean(jdbc);
    }

    private List<RequestBuilder> everyProtectedEndpoint() {
        long v = ashasVideo.getId();
        long j = ashasJob.getId();
        return List.of(
                get("/api/auth/me"),
                get("/api/videos"),
                get("/api/videos/" + v),
                get("/api/videos/" + v + "/stream"),
                multipart("/api/videos").file("file", new byte[] {1}).with(Login.csrfToken()),
                get("/api/jobs/" + j),
                post("/api/jobs/" + j + "/retry").with(Login.csrfToken()),
                post("/api/search").with(Login.csrfToken()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"a garden\"}"),
                multipart("/api/search/image").file("file", new byte[] {1}).with(Login.csrfToken()),
                get("/api/search/history"),
                get("/api/frames/" + ashasFrame + "/thumbnail"),
                get("/api/admin/users"));
    }

    @Test
    void everyEndpointNeedsALogin() throws Exception {
        for (RequestBuilder request : everyProtectedEndpoint()) {
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Log in first."));
        }
        mvc.perform(get("/api/no-such-page")).andExpect(status().isUnauthorized());
    }

    @Test
    void anExpiredChangedOrOrphanTokenIsNotALogin() throws Exception {
        JwtService yesterday = new JwtService(props, Clock.fixed(Instant.now().minusSeconds(24 * 3600), ZoneOffset.UTC));
        String good = jwt.create(asha.getId());
        User gone = users.save(new User("Gone", "gone@example.com", "x", Role.USER));
        String orphan = jwt.create(gone.getId());
        users.delete(gone);

        for (String token : List.of(yesterday.create(asha.getId()), good.substring(0, good.length() - 3) + "abc", orphan)) {
            mvc.perform(get("/api/videos").cookie(new Cookie(JwtService.COOKIE, token)))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(get("/api/videos").cookie(new Cookie(JwtService.COOKIE, good))).andExpect(status().isOk());
    }

    @Test
    void aLoggedInRequestThatChangesSomethingStillNeedsTheCsrfToken() throws Exception {
        Cookie login = Login.cookie(jwt, asha);
        mvc.perform(post("/api/jobs/" + ashasJob.getId() + "/retry").cookie(login))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail", Matchers.startsWith("The security token (CSRF)")));
        mvc.perform(get("/api/jobs/" + ashasJob.getId()).cookie(login)).andExpect(status().isOk());  // reading needs none
    }

    @Test
    void aUserSeesOnlyTheirOwnVideos() throws Exception {
        User ben = users.save(new User("Ben", "ben@example.com", "x", Role.USER));
        MockMvc asBen = Login.as(context, jwt, ben);

        asBen.perform(get("/api/videos")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        asBen.perform(get("/api/videos/" + ashasVideo.getId())).andExpect(status().isNotFound());
        asBen.perform(get("/api/videos/" + ashasVideo.getId() + "/stream")).andExpect(status().isNotFound());
        asBen.perform(get("/api/jobs/" + ashasJob.getId())).andExpect(status().isNotFound());
        asBen.perform(post("/api/jobs/" + ashasJob.getId() + "/retry")).andExpect(status().isNotFound());
        asBen.perform(get("/api/frames/" + ashasFrame + "/thumbnail")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Frame " + ashasFrame + " was not found."));
    }

    @Test
    void anAdminSeesEveryonesVideos() throws Exception {
        videos.save(new Video(admin, "Admin's own", "x"));
        MockMvc asAdmin = Login.as(context, jwt, admin);

        asAdmin.perform(get("/api/videos")).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].title").value(Matchers.containsInAnyOrder("Asha's garden", "Admin's own")));
        asAdmin.perform(get("/api/videos/" + ashasVideo.getId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Asha's garden"));
        asAdmin.perform(get("/api/jobs/" + ashasJob.getId())).andExpect(status().isOk());
        // The owner check passed: only the (test) file itself is missing.
        asAdmin.perform(get("/api/frames/" + ashasFrame + "/thumbnail")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("The thumbnail file is missing."));
        asAdmin.perform(get("/api/admin/users")).andExpect(status().isOk());
    }
}
