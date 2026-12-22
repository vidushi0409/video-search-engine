package com.videosearch.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * TEMPORARY, replaced in step 3.3 (login, CSRF, roles, ownership checks).
 *
 * <p>Until login exists every request is allowed and CSRF is off, so the upload can be tried
 * with curl. To keep that safe, application.yml sets server.address to 127.0.0.1: only this
 * computer can reach the application.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .csrf(csrf -> csrf.disable());
        return http.build();
    }
}
