package com.videosearch.support;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.videosearch.entity.User;
import com.videosearch.security.JwtService;
import jakarta.servlet.http.Cookie;
import java.util.Arrays;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Test requests that go through the real security filters. */
public final class Login {

    private Login() {
    }

    /** A MockMvc whose every request carries this user's real login cookie and a CSRF token. */
    public static MockMvc as(WebApplicationContext context, JwtService jwt, User user) {
        return MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .defaultRequest(get("/").cookie(cookie(jwt, user)).with(csrfToken()))
                .build();
    }

    /** A MockMvc with no login and no CSRF token: requests are sent exactly as written. */
    public static MockMvc anonymous(WebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    /**
     * The CSRF token sent the way a page's script sends it: the XSRF-TOKEN cookie and the same
     * value in the X-XSRF-TOKEN header. (spring-security-test's csrf() sends the masked form of
     * the token, which csrf.spa() does not accept in a header.)
     */
    public static RequestPostProcessor csrfToken() {
        return request -> {
            Cookie[] old = request.getCookies() == null ? new Cookie[0] : request.getCookies();
            Cookie[] all = Arrays.copyOf(old, old.length + 1);
            all[old.length] = new Cookie("XSRF-TOKEN", "test-csrf-token");
            request.setCookies(all);
            request.addHeader("X-XSRF-TOKEN", "test-csrf-token");
            return request;
        };
    }

    public static Cookie cookie(JwtService jwt, User user) {
        return new Cookie(JwtService.COOKIE, jwt.create(user.getId()));
    }
}
