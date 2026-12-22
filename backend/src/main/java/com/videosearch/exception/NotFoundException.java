package com.videosearch.exception;

/**
 * The thing does not exist, or it belongs to someone else. Both give the same 404, so nobody
 * can find out which ids other users have. Becomes a 404 answer.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
