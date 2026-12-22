package com.videosearch.service;

import com.videosearch.dto.JobResponse;
import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.exception.ConflictException;
import com.videosearch.exception.NotFoundException;
import com.videosearch.repository.ProcessingJobRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Job status and retry (DESIGN.md FR-6, FR-7). Every call checks that the user owns the video. */
@Service
public class JobService {

    private final ProcessingJobRepository jobs;
    private final ApplicationEventPublisher events;

    public JobService(ProcessingJobRepository jobs, ApplicationEventPublisher events) {
        this.jobs = jobs;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public JobResponse get(long ownerId, long jobId) {
        return JobResponse.of(owned(ownerId, jobId));
    }

    /**
     * Queues a FAILED job again. It continues from chunks_done: the chunks saved before the
     * failure are not processed again.
     */
    @Transactional
    public JobResponse retry(long ownerId, long jobId) {
        ProcessingJob job = owned(ownerId, jobId);
        if (job.getStatus() != JobStatus.FAILED) {
            throw new ConflictException("Only a failed job can be retried; this one is "
                    + job.getStatus() + ".");
        }
        job.setStatus(JobStatus.QUEUED);
        job.setErrorMessage(null);
        job.setFinishedAt(null);
        events.publishEvent(new JobQueuedEvent(job.getId()));   // the worker starts after commit
        return JobResponse.of(job);
    }

    private ProcessingJob owned(long ownerId, long jobId) {
        return jobs.findByIdAndVideoOwnerId(jobId, ownerId)
                .orElseThrow(() -> new NotFoundException("Job " + jobId + " was not found."));
    }
}
