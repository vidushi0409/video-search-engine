package com.videosearch.exception;

/** The request itself is wrong (for example an unsupported file type). Becomes a 400 answer. */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
