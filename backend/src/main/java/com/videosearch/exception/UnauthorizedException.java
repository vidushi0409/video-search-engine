package com.videosearch.exception;

/** Wrong email or password. Becomes a 401 answer. */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
