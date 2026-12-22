package com.videosearch.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.repository.UserRepository;
import com.videosearch.security.JwtService;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.Login;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

/** Register, log in, log out and the admin's user list, through the real security filters. */
@SpringBootTest
@ActiveProfiles("test")
class AuthApiTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwt;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = Login.anonymous(context);
    }

    @AfterEach
    void clean() {
        DatabaseCleaner.clean(jdbc);
    }

    private ResultActions postJson(String url, String json) throws Exception {
        return mvc.perform(post(url).with(Login.csrfToken()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions register(String name, String email, String password) throws Exception {
        return postJson("/api/auth/register",
                "{\"name\":\"" + name + "\",\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    @Test
    void registeringCreatesAUserAndLogsIn() throws Exception {
        MockHttpServletResponse response = register("  Asha ", " Asha@Example.COM ", "correct horse")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Asha"))
                .andExpect(jsonPath("$.email").value("asha@example.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(cookie().httpOnly(JwtService.COOKIE, true))
                .andExpect(cookie().sameSite(JwtService.COOKIE, "Lax"))
                .andExpect(cookie().path(JwtService.COOKIE, "/"))
                .andReturn().getResponse();

        User saved = users.findByEmail("asha@example.com").orElseThrow();
        assertThat(saved.getPasswordHash()).startsWith("$2a$10$").doesNotContain("correct horse");
        // The cookie it got is a real login.
        mvc.perform(get("/api/auth/me").cookie(response.getCookie(JwtService.COOKIE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("asha@example.com"));
    }

    @Test
    void anEmailCanBeRegisteredOnlyOnce() throws Exception {
        register("Asha", "asha@example.com", "correct horse").andExpect(status().isCreated());
        register("Someone", "ASHA@example.com", "another password").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("An account with this email already exists. Log in instead."));
    }

    @Test
    void badRegistrationsAreRefusedWithAReason() throws Exception {
        register(" ", "a@example.com", "correct horse").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Enter your name."));
        register("A", "not-an-email", "correct horse").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Enter a valid email address."));
        register("A", "a@example.com", "short").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("A password needs at least 8 characters."));
        register("A", "a@example.com", "x".repeat(65)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("A password can be at most 64 characters."));
        // 30 characters but 90 bytes: BCrypt would silently ignore everything after byte 72.
        register("A", "a@example.com", "€".repeat(30)).andExpect(status().isBadRequest());
        register("x".repeat(101), "a@example.com", "correct horse").andExpect(status().isBadRequest());
        postJson("/api/auth/register", "{").andExpect(status().isBadRequest());
        assertThat(users.count()).isZero();
    }

    @Test
    void loggingInWithTheRightPasswordSetsTheCookie() throws Exception {
        register("Asha", "asha@example.com", "correct horse");

        postJson("/api/auth/login", "{\"email\":\"ASHA@example.com\",\"password\":\"correct horse\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Asha"))
                .andExpect(cookie().httpOnly(JwtService.COOKIE, true))
                .andExpect(cookie().value(JwtService.COOKIE, startsWith("eyJ")));
    }

    @Test
    void aWrongPasswordAndAnUnknownEmailGetTheSameAnswer() throws Exception {
        register("Asha", "asha@example.com", "correct horse");

        postJson("/api/auth/login", "{\"email\":\"asha@example.com\",\"password\":\"wrong horse\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Wrong email or password."))
                .andExpect(cookie().doesNotExist(JwtService.COOKIE));
        postJson("/api/auth/login", "{\"email\":\"nobody@example.com\",\"password\":\"correct horse\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Wrong email or password."));
        postJson("/api/auth/login", "{}").andExpect(status().isUnauthorized());
    }

    @Test
    void loggingOutDeletesTheCookie() throws Exception {
        postJson("/api/auth/logout", "")
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(JwtService.COOKIE, 0))
                .andExpect(cookie().value(JwtService.COOKIE, ""));
    }

    @Test
    void theCsrfTokenWorksTheWayABrowserUsesIt() throws Exception {
        register("Asha", "asha@example.com", "correct horse");
        String login = "{\"email\":\"asha@example.com\",\"password\":\"correct horse\"}";

        // Without a token even login is refused, so another site cannot log you in as someone else.
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(login))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail", startsWith("The security token (CSRF) is missing")));

        // Any page load gives the browser an XSRF-TOKEN cookie; its script sends it back as a header.
        Cookie xsrf = mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(cookie().httpOnly("XSRF-TOKEN", false))
                .andReturn().getResponse().getCookie("XSRF-TOKEN");
        mvc.perform(post("/api/auth/login").cookie(xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON).content(login))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").cookie(xsrf).header("X-XSRF-TOKEN", "made-up")
                        .contentType(MediaType.APPLICATION_JSON).content(login))
                .andExpect(status().isForbidden());
    }

    @Test
    void onlyAnAdminCanListTheUsers() throws Exception {
        User admin = users.save(new User("Admin", "admin@example.com", "x", Role.ADMIN));
        User asha = users.save(new User("Asha", "asha@example.com", "x", Role.USER));

        mvc.perform(get("/api/admin/users").cookie(Login.cookie(jwt, asha)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("You do not have permission to do this."));
        mvc.perform(get("/api/admin/users").cookie(Login.cookie(jwt, admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].email").value("asha@example.com"))
                .andExpect(jsonPath("$[1].role").value("USER"))
                .andExpect(jsonPath("$[1].videoCount").value(0))
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());
    }
}
