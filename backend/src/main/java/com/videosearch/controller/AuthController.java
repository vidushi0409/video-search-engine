package com.videosearch.controller;

import com.videosearch.dto.LoginRequest;
import com.videosearch.dto.RegisterRequest;
import com.videosearch.dto.UserResponse;
import com.videosearch.entity.User;
import com.videosearch.security.CurrentUser;
import com.videosearch.security.JwtService;
import com.videosearch.service.AuthService;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Register, log in, log out, and who is logged in (DESIGN.md 10.6). */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService auth;
    private final JwtService jwt;

    public AuthController(AuthService auth, JwtService jwt) {
        this.auth = auth;
        this.jwt = jwt;
    }

    /** Creates the account and logs it in straight away: 201 with the login cookie. */
    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(@RequestBody RegisterRequest request) {
        User user = auth.register(request);
        return ResponseEntity.created(URI.create("/api/auth/me"))
                .header(HttpHeaders.SET_COOKIE, jwt.loginCookie(jwt.create(user.getId())).toString())
                .body(UserResponse.of(user));
    }

    @PostMapping("/login")
    public ResponseEntity<UserResponse> login(@RequestBody LoginRequest request) {
        User user = auth.login(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, jwt.loginCookie(jwt.create(user.getId())).toString())
                .body(UserResponse.of(user));
    }

    /**
     * Tells the browser to delete the cookie. The token itself stays valid until it expires
     * (nothing is stored on the server), so a copy taken earlier would still work until then.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, jwt.logoutCookie().toString())
                .build();
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal CurrentUser user) {
        return UserResponse.of(user);
    }
}
