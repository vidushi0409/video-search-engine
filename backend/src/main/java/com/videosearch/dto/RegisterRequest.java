package com.videosearch.dto;

/** POST /api/auth/register, e.g. {"name": "Asha", "email": "asha@example.com", "password": "..."}. */
public record RegisterRequest(String name, String email, String password) {

    /** Never print the password, not even in logs or test failures. */
    @Override
    public String toString() {
        return "RegisterRequest[name=" + name + ", email=" + email + ", password=***]";
    }
}
