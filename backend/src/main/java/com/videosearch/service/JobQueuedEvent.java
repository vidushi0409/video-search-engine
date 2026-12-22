package com.videosearch.service;

/** Published when a job is created or retried; handled once the transaction has committed. */
public record JobQueuedEvent(long jobId) {
}
