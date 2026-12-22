package com.videosearch.dto;

/** POST /api/auth/login, e.g. {"email": "asha@example.com", "password": "..."}. */
public record LoginRequest(String email, String password) {

    /** Never print the password, not even in logs or test failures. */
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=***]";
    }
}
