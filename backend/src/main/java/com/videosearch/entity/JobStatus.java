package com.videosearch.entity;

/** The life of a processing job (DESIGN.md FR-6). Stored by name in processing_jobs.status. */
public enum JobStatus {
    QUEUED,
    PROCESSING,
    COMPLETED,
    FAILED
}
