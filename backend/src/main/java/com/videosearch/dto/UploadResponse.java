package com.videosearch.dto;

/** Answer to an upload: the new video, its job, and the job's status (QUEUED). */
public record UploadResponse(long videoId, long jobId, String status) {
}
