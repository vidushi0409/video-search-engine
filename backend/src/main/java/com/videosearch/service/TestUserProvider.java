package com.videosearch.service;

import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * TEMPORARY, replaced in step 3.3: until login exists, every request acts as one built-in
 * test user, created the first time it is needed. Its password "hash" is not a real hash,
 * so nobody can ever log in as this user.
 */
@Service
public class TestUserProvider {

    public static final String EMAIL = "test-user@localhost";

    private final UserRepository users;

    public TestUserProvider(UserRepository users) {
        this.users = users;
    }

    @Transactional
    public long currentUserId() {
        return users.findByEmail(EMAIL)
                .orElseGet(() -> users.save(new User("Test user", EMAIL, "!login-disabled", Role.USER)))
                .getId();
    }
}
