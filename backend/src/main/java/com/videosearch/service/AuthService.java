package com.videosearch.service;

import com.videosearch.dto.LoginRequest;
import com.videosearch.dto.RegisterRequest;
import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.exception.BadRequestException;
import com.videosearch.exception.ConflictException;
import com.videosearch.exception.UnauthorizedException;
import com.videosearch.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registering and logging in (FR-1). Passwords are stored only as BCrypt hashes. New accounts
 * are always USER; an ADMIN is made by changing the role in the database.
 */
@Service
public class AuthService {

    static final int MAX_NAME_CHARS = 100;
    static final int MAX_EMAIL_CHARS = 255;
    static final int MIN_PASSWORD_CHARS = 8;
    static final int MAX_PASSWORD_CHARS = 64;
    /** BCrypt uses only the first 72 bytes; Spring refuses longer passwords. */
    static final int MAX_PASSWORD_BYTES = 72;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final String WRONG_LOGIN = "Wrong email or password.";

    private final UserRepository users;
    private final PasswordEncoder encoder;
    /** Checked when the email is unknown, so that case takes as long as a wrong password. */
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        this.encoder = encoder;
        this.dummyHash = encoder.encode("no user has this password");
    }

    @Transactional
    public User register(RegisterRequest request) {
        String name = request.name() == null ? "" : request.name().strip();
        if (name.isEmpty()) {
            throw new BadRequestException("Enter your name.");
        }
        if (name.length() > MAX_NAME_CHARS) {
            throw new BadRequestException("A name can be at most " + MAX_NAME_CHARS + " characters.");
        }
        String email = normalizeEmail(request.email());
        if (email.length() > MAX_EMAIL_CHARS || !EMAIL.matcher(email).matches()) {
            throw new BadRequestException("Enter a valid email address.");
        }
        String password = request.password() == null ? "" : request.password();
        if (password.length() < MIN_PASSWORD_CHARS) {
            throw new BadRequestException("A password needs at least " + MIN_PASSWORD_CHARS + " characters.");
        }
        if (password.length() > MAX_PASSWORD_CHARS
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new BadRequestException("A password can be at most " + MAX_PASSWORD_CHARS + " characters.");
        }
        if (users.existsByEmail(email)) {
            throw new ConflictException(alreadyRegistered());
        }
        try {
            return users.saveAndFlush(new User(name, email, encoder.encode(password), Role.USER));
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException(alreadyRegistered());   // registered at the same moment
        }
    }

    /** The same answer for an unknown email and a wrong password, so accounts cannot be probed. */
    @Transactional(readOnly = true)
    public User login(LoginRequest request) {
        String password = request.password() == null ? "" : request.password();
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new UnauthorizedException(WRONG_LOGIN);
        }
        Optional<User> user = users.findByEmail(normalizeEmail(request.email()));
        boolean matches = encoder.matches(password, user.map(User::getPasswordHash).orElse(dummyHash));
        if (user.isEmpty() || !matches) {
            throw new UnauthorizedException(WRONG_LOGIN);
        }
        return user.get();
    }

    /** "  Asha@Example.COM " and "asha@example.com" are the same account. */
    static String normalizeEmail(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static String alreadyRegistered() {
        return "An account with this email already exists. Log in instead.";
    }
}
