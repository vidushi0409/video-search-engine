package com.videosearch.service;

import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.repository.ProcessingJobRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * At start-up, queues every job that was QUEUED or PROCESSING when the application stopped
 * (DESIGN.md 10.3). The queue lives in memory, so without this such jobs would wait forever.
 * Each continues from its chunks_done; ChunkStore makes redoing a half-finished chunk safe.
 */
@Component
public class JobRecovery {

    private static final Logger log = LoggerFactory.getLogger(JobRecovery.class);

    private final ProcessingJobRepository jobs;
    private final ProcessingService processing;
    private final TransactionTemplate tx;

    public JobRecovery(ProcessingJobRepository jobs, ProcessingService processing,
            PlatformTransactionManager transactionManager) {
        this.jobs = jobs;
        this.processing = processing;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverUnfinishedJobs() {
        List<Long> ids = tx.execute(status -> {
            List<ProcessingJob> unfinished =
                    jobs.findByStatusInOrderByIdAsc(List.of(JobStatus.QUEUED, JobStatus.PROCESSING));
            unfinished.forEach(job -> job.setStatus(JobStatus.QUEUED));   // waiting for the worker
            return unfinished.stream().map(ProcessingJob::getId).toList();
        });
        if (ids == null || ids.isEmpty()) {
            return;
        }
        log.info("Recovering {} unfinished job(s): {}", ids.size(), ids);
        ids.forEach(processing::process);     // committed above, so the worker will find them
    }
}
