package com.videosearch.repository;

import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessingJobRepository extends JpaRepository<ProcessingJob, Long> {

    Optional<ProcessingJob> findByVideoId(Long videoId);

    List<ProcessingJob> findByVideoIdIn(Collection<Long> videoIds);

    /** Empty when the job does not exist or its video belongs to someone else: both become 404. */
    Optional<ProcessingJob> findByIdAndVideoOwnerId(Long id, Long ownerId);

    /** Used at start-up to find unfinished jobs (QUEUED, PROCESSING), oldest first. */
    List<ProcessingJob> findByStatusInOrderByIdAsc(Collection<JobStatus> statuses);
}
