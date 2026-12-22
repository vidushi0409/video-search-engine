package com.videosearch.dto;

import com.videosearch.entity.User;
import com.videosearch.security.CurrentUser;

/** A user as the API shows it: never the password hash. */
public record UserResponse(long id, String name, String email, String role) {

    public static UserResponse of(User user) {
        return new UserResponse(user.getId(), user.getName(), user.getEmail(), user.getRole().name());
    }

    public static UserResponse of(CurrentUser user) {
        return new UserResponse(user.id(), user.name(), user.email(), user.role().name());
    }
}
