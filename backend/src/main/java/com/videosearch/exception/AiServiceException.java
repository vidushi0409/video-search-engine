package com.videosearch.exception;

/**
 * The Python AI service could not do what was asked: it is not running, it timed out, it
 * refused the request, or it uses a different model. The message is written for a person,
 * because it is stored in the job and shown as the reason it FAILED.
 */
public class AiServiceException extends RuntimeException {

    public AiServiceException(String message) {
        super(message);
    }

    public AiServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
