package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.videosearch.dto.LoginRequest;
import com.videosearch.dto.RegisterRequest;
import com.videosearch.exception.ConflictException;
import com.videosearch.exception.UnauthorizedException;
import com.videosearch.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The cases a real database cannot easily produce: two registrations with one email at the same
 * moment, and checks that must happen without touching the database. AuthApiTest covers the rest.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UserRepository users;
    @Mock private PasswordEncoder encoder;
    private AuthService auth;

    @BeforeEach
    void setUp() {
        when(encoder.encode("no user has this password")).thenReturn("$dummy");
        auth = new AuthService(users, encoder);
    }

    @Test
    void twoRegistrationsAtTheSameMomentGiveTheSameAnswerAsADuplicate() {
        // Both passed existsByEmail; the database's UNIQUE constraint stops the second one.
        when(users.existsByEmail("asha@example.com")).thenReturn(false);
        when(encoder.encode("long enough")).thenReturn("$hash");
        when(users.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("users_email_key"));

        assertThatThrownBy(() -> auth.register(new RegisterRequest("Asha", " Asha@Example.com ", "long enough")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("An account with this email already exists. Log in instead.");
    }

    @Test
    void aPasswordBCryptWouldCutIsRefusedLikeAWrongOne() {
        String tooManyBytes = "é".repeat(37);                // 37 characters, 74 bytes: BCrypt uses only 72

        assertThatThrownBy(() -> auth.login(new LoginRequest("asha@example.com", tooManyBytes)))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Wrong email or password.");
        verifyNoInteractions(users);
    }

    @Test
    void anUnknownEmailStillChecksAHashSoItTakesAsLongAsAWrongPassword() {
        when(users.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> auth.login(new LoginRequest("  Nobody@Example.com", "whatever1")))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Wrong email or password.");
        verify(encoder).matches("whatever1", "$dummy");
    }
}
