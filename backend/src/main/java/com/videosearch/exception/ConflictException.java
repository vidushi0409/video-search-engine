package com.videosearch.exception;

/** The request is fine but not possible right now (e.g. retrying a job that did not fail). 409. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
