package com.videosearch.dto;

import com.videosearch.entity.Role;
import java.time.Instant;

/** One row of GET /api/admin/users. Built directly by the query in UserRepository. */
public record AdminUserResponse(Long id, String name, String email, Role role, Instant createdAt,
        Long videoCount) {
}
