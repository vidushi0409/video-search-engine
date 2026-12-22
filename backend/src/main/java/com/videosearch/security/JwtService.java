package com.videosearch.security;

import com.videosearch.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Login tokens (DESIGN.md 10.5): a JWT signed with HMAC-SHA256, holding only the user id and
 * an expiry, sent in an HttpOnly cookie. Anyone can read a JWT's contents, but only the holder
 * of the secret can make one whose signature checks out, so a changed or made-up token fails.
 */
@Component
public class JwtService {

    public static final String COOKIE = "AUTH_TOKEN";
    /** HMAC-SHA256 needs a key of at least 256 bits. */
    static final int MIN_SECRET_BYTES = 32;
    private static final String ISSUER = "videosearch";

    private final SecretKey key;
    private final Duration lifetime;
    private final boolean cookieSecure;
    private final Clock clock;

    @Autowired
    public JwtService(AppProperties props) {
        this(props, Clock.systemUTC());
    }

    /** With a chosen clock, so tests can make tokens that are already expired. */
    JwtService(AppProperties props, Clock clock) {
        String secret = props.jwt().secret();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("app.jwt.secret (JWT_SECRET) is missing or shorter than "
                    + MIN_SECRET_BYTES + " bytes. Put a random one in backend/.env, for example the "
                    + "output of: openssl rand -base64 32");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.lifetime = Duration.ofMinutes(props.jwt().expiryMinutes());
        this.cookieSecure = props.jwt().cookieSecure();
        this.clock = clock;
    }

    public String create(long userId) {
        Instant now = clock.instant();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(Long.toString(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(lifetime)))
                .signWith(key)
                .compact();
    }

    /** The user id in a valid token; empty if it is changed, made up, expired or not a JWT. */
    public Optional<Long> userId(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(ISSUER)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return Optional.of(Long.parseLong(claims.getSubject()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * HttpOnly: page scripts cannot read it, so an injected script cannot steal it.
     * SameSite=Lax: other sites' forms and scripts do not get it sent along (CSRF protection
     * on top of the CSRF token). Secure: only over HTTPS, when cookie-secure is true.
     */
    public ResponseCookie loginCookie(String token) {
        return cookie(token, lifetime);
    }

    public ResponseCookie logoutCookie() {
        return cookie("", Duration.ZERO);
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }
}
