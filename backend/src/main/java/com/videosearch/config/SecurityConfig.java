package com.videosearch.config;

import com.videosearch.repository.UserRepository;
import com.videosearch.security.CsrfCookieFilter;
import com.videosearch.security.JwtAuthenticationFilter;
import com.videosearch.security.JwtService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;

/**
 * Login, CSRF and role rules (DESIGN.md 10.5).
 *
 * <ul>
 *   <li>Login state is the JWT cookie (JwtService), so there is no server session.</li>
 *   <li>CSRF stays on for every POST, PATCH and DELETE, login included. {@code csrf.spa()}
 *       keeps the token in the cookie XSRF-TOKEN (sent with every answer by
 *       CsrfCookieFilter), which page scripts read and send back as the header X-XSRF-TOKEN;
 *       a plain HTML form sends Thymeleaf's hidden _csrf field instead. Another site can make the browser send our cookies, but it
 *       cannot read them, so it cannot send the header.</li>
 *   <li>Everything needs a login except register, login and logout, the login and register
 *       pages, and static files; /api/admin/** needs the ADMIN role. Which videos a user may
 *       touch is checked in the services (owner).</li>
 *   <li>API errors are JSON: 401 "Log in first.", 403 for a missing CSRF token or role. A page
 *       asked for without a login redirects to /login instead.</li>
 *   <li>A Content Security Policy lets the browser run scripts and styles only from our own
 *       server, so even an injected {@code <script>} would not run.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    /** img-src blob: is the preview of a chosen photo; data: is Bootstrap's built-in icons. */
    static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self' blob: data:; media-src 'self'; object-src 'none'; base-uri 'self'; "
            + "form-action 'self'; frame-ancestors 'none'";

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwt, UserRepository users)
            throws Exception {
        http.csrf(csrf -> csrf.spa())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())          // our own POST /api/auth/logout
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login",
                                "/api/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/login", "/register", "/css/**", "/js/**",
                                "/webjars/**", "/favicon.ico").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, e) -> {
                            if (request.getRequestURI().startsWith("/api/")) {
                                problem(response, 401, "Unauthorized", "Log in first.");
                            } else {
                                response.sendRedirect("/login");
                            }
                        })
                        .accessDeniedHandler((request, response, e) -> problem(response, 403, "Forbidden",
                                e instanceof CsrfException
                                        ? "The security token (CSRF) is missing or out of date. Reload the page and try again."
                                        : "You do not have permission to do this.")))
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(CSP)))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .addFilterBefore(new JwtAuthenticationFilter(jwt, users), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** The same ProblemDetail JSON as GlobalExceptionHandler (the messages contain no quotes). */
    private static void problem(HttpServletResponse response, int status, String title, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":"
                + status + ",\"detail\":\"" + detail + "\"}");
    }
}
