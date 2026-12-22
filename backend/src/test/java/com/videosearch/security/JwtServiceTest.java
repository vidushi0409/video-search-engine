package com.videosearch.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.videosearch.config.AppProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;

class JwtServiceTest {

    private static final String SECRET = "a-test-secret-that-is-long-enough-1234567890";

    private static AppProperties props(String secret, boolean secureCookie) {
        return new AppProperties("../storage", "http://127.0.0.1:8000", "model", 60, 1L << 30,
                new AppProperties.Search(0, 0, 0.03, 3, 30),
                new AppProperties.Jwt(secret, 120, secureCookie));
    }

    private static JwtService at(Instant now) {
        return new JwtService(props(SECRET, false), Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void aTokenGivesBackItsUserId() {
        JwtService jwt = new JwtService(props(SECRET, false));
        assertThat(jwt.userId(jwt.create(42))).contains(42L);
    }

    @Test
    void aChangedTokenIsRefused() {
        JwtService jwt = new JwtService(props(SECRET, false));
        String token = jwt.create(42);
        String[] parts = token.split("\\.");
        // Swap the payload for one that says user 1: the signature no longer matches.
        String forged = parts[0] + "." + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"iss\":\"videosearch\",\"sub\":\"1\"}".getBytes()) + "." + parts[2];
        assertThat(jwt.userId(forged)).isEmpty();
        assertThat(jwt.userId(token.substring(0, token.length() - 2) + "xx")).isEmpty();
        assertThat(jwt.userId("not a token")).isEmpty();
        assertThat(jwt.userId("")).isEmpty();
    }

    @Test
    void aTokenSignedWithAnotherSecretIsRefused() {
        JwtService other = new JwtService(props("another-secret-that-is-also-long-enough-0987", false));
        assertThat(new JwtService(props(SECRET, false)).userId(other.create(42))).isEmpty();
    }

    @Test
    void aTokenStopsWorkingWhenItExpires() {
        Instant start = Instant.parse("2026-12-22T10:00:00Z");
        String token = at(start).create(42);
        assertThat(at(start.plus(Duration.ofMinutes(119))).userId(token)).contains(42L);
        assertThat(at(start.plus(Duration.ofMinutes(121))).userId(token)).isEmpty();
    }

    @Test
    void aMissingOrShortSecretStopsTheApplicationFromStarting() {
        assertThatThrownBy(() -> new JwtService(props(null, false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET");
        assertThatThrownBy(() -> new JwtService(props("too-short", false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32 bytes");
    }

    @Test
    void theCookieIsHttpOnlyAndSameSiteLax() {
        ResponseCookie cookie = new JwtService(props(SECRET, false)).loginCookie("t");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Lax");
        assertThat(cookie.isSecure()).isFalse();
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofMinutes(120));
        assertThat(new JwtService(props(SECRET, true)).loginCookie("t").isSecure()).isTrue();
        assertThat(new JwtService(props(SECRET, false)).logoutCookie().getMaxAge()).isZero();
    }
}
