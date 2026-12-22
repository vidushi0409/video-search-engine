package com.videosearch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * The background job that turns one video into searchable frames, one chunk at a time.
 * {@code chunksDone} is both the progress and the place a retry or restart resumes from.
 */
@Entity
@Table(name = "processing_jobs")
public class ProcessingJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "video_id", nullable = false, unique = true)
    private Video video;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private JobStatus status = JobStatus.QUEUED;

    @Column(name = "chunks_total")
    private Integer chunksTotal;

    @Column(name = "chunks_done", nullable = false)
    private int chunksDone;

    @Column(name = "frames_sampled", nullable = false)
    private int framesSampled;

    @Column(name = "frames_kept", nullable = false)
    private int framesKept;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    /** For JPA only. */
    protected ProcessingJob() {
    }

    public ProcessingJob(Video video) {
        this.video = video;
    }

    /** Progress from 0 to 100, or 0 while the number of chunks is not known yet. */
    public int progressPercent() {
        if (chunksTotal == null || chunksTotal <= 0) {
            return 0;
        }
        return (int) Math.min(100, Math.round(100.0 * chunksDone / chunksTotal));
    }

    public Long getId() {
        return id;
    }

    public Video getVideo() {
        return video;
    }

    public JobStatus getStatus() {
        return status;
    }

    public void setStatus(JobStatus status) {
        this.status = status;
    }

    public Integer getChunksTotal() {
        return chunksTotal;
    }

    public void setChunksTotal(Integer chunksTotal) {
        this.chunksTotal = chunksTotal;
    }

    public int getChunksDone() {
        return chunksDone;
    }

    public void setChunksDone(int chunksDone) {
        this.chunksDone = chunksDone;
    }

    public int getFramesSampled() {
        return framesSampled;
    }

    public void setFramesSampled(int framesSampled) {
        this.framesSampled = framesSampled;
    }

    public int getFramesKept() {
        return framesKept;
    }

    public void setFramesKept(int framesKept) {
        this.framesKept = framesKept;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
