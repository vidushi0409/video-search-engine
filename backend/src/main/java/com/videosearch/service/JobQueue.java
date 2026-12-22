package com.videosearch.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Hands a new job to the background worker, but only AFTER the upload's transaction has
 * committed. Started earlier, the worker could look for the job before it is saved and not
 * find it (DESIGN.md 10.3).
 */
@Component
public class JobQueue {

    private final ProcessingService processing;

    public JobQueue(ProcessingService processing) {
        this.processing = processing;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onJobQueued(JobQueuedEvent event) {
        processing.process(event.jobId());     // @Async: returns at once, the worker does the rest
    }
}
