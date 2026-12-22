package com.videosearch.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.repository.UserRepository;
import com.videosearch.security.JwtService;
import com.videosearch.support.DatabaseCleaner;
import com.videosearch.support.Login;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;

/** The web pages and their security: who sees what, headers, and safe output of user text. */
@SpringBootTest
@ActiveProfiles("test")
class PageTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    private MockMvc anonymous;
    private User asha;

    @BeforeEach
    void setUp() {
        anonymous = Login.anonymous(context);
        asha = users.save(new User("Asha <b>bold</b>", "asha@example.com", "x", Role.USER));
    }

    @AfterEach
    void clean() {
        DatabaseCleaner.clean(jdbc);
    }

    @Test
    void theLoginAndRegisterPagesAreOpenToEveryone() throws Exception {
        anonymous.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"login-form\"")))
                .andExpect(cookie().exists("XSRF-TOKEN"));            // the page's script needs it to log in
        anonymous.perform(get("/register")).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"register-form\"")));
    }

    @Test
    void otherPagesSendAnonymousVisitorsToTheLoginPage() throws Exception {
        for (String page : new String[] {"/", "/search", "/videos/1"}) {
            anonymous.perform(get(page)).andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
        }
        anonymous.perform(get("/api/videos")).andExpect(status().isUnauthorized());   // the API still answers 401
    }

    @Test
    void aLoggedInUserGetsThePages() throws Exception {
        MockMvc mvc = Login.as(context, jwt, asha);
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(content().string(containsString("id=\"upload-form\"")));
        mvc.perform(get("/search")).andExpect(status().isOk()).andExpect(content().string(containsString("id=\"search-form\"")));
        mvc.perform(get("/videos/7")).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-video-id=\"7\"")));
        mvc.perform(get("/login")).andExpect(redirectedUrl("/"));             // already logged in
    }

    @Test
    void userTextIsEscapedInThePage() throws Exception {
        Login.as(context, jwt, asha).perform(get("/"))
                .andExpect(content().string(containsString("Asha &lt;b&gt;bold&lt;/b&gt;")))
                .andExpect(content().string(not(containsString("<b>bold</b>"))));
    }

    @Test
    void pagesOnlyAllowScriptsFromOurOwnServer() throws Exception {
        Login.as(context, jwt, asha).perform(get("/"))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void scriptsStylesAndBootstrapNeedNoLogin() throws Exception {
        anonymous.perform(get("/js/api.js")).andExpect(status().isOk());
        anonymous.perform(get("/css/app.css")).andExpect(status().isOk());
        anonymous.perform(get("/webjars/bootstrap/5.3.8/css/bootstrap.min.css")).andExpect(status().isOk());
        anonymous.perform(get("/webjars/bootstrap/5.3.8/js/bootstrap.bundle.min.js")).andExpect(status().isOk());
    }
}
