package com.videosearch.security;

import com.videosearch.entity.Role;
import com.videosearch.entity.User;

/**
 * The logged-in user of the current request, read fresh from the database by
 * JwtAuthenticationFilter. Controllers get it with {@code @AuthenticationPrincipal}.
 */
public record CurrentUser(long id, String name, String email, Role role) {

    public static CurrentUser of(User user) {
        return new CurrentUser(user.getId(), user.getName(), user.getEmail(), user.getRole());
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }

    /**
     * Whose videos this user may see: only their own (their id), or everyone's (null) for an
     * ADMIN. Services pass this to the repositories, so every query checks the owner.
     */
    public Long ownerScope() {
        return isAdmin() ? null : id;
    }
}
