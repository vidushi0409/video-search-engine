package com.videosearch.exception;

/** The uploaded file is larger than app.max-upload-bytes. Becomes a 413 answer. */
public class PayloadTooLargeException extends RuntimeException {

    public PayloadTooLargeException(String message) {
        super(message);
    }
}
