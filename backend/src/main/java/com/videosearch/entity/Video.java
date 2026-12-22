package com.videosearch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * One uploaded video. Paths are relative to the storage folder, e.g.
 * {@code videos/12/original.mov} and {@code videos/12/playable.mp4}. Its frames live in
 * the frames table and are handled by the JDBC FrameRepository, not by JPA.
 */
@Entity
@Table(name = "videos")
public class Video {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** LAZY: loading a video does not load its owner until asked; getId() needs no query. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false)
    private String title;

    @Column(name = "original_path", columnDefinition = "text")
    private String originalPath;

    @Column(name = "playable_path", columnDefinition = "text")
    private String playablePath;

    @Column(name = "duration_sec")
    private Double durationSec;

    private String tags;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    /** For JPA only. */
    protected Video() {
    }

    public Video(User owner, String title, String tags) {
        this.owner = owner;
        this.title = title;
        this.tags = tags;
    }

    @PrePersist
    void onCreate() {
        if (uploadedAt == null) {
            uploadedAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public User getOwner() {
        return owner;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getOriginalPath() {
        return originalPath;
    }

    public void setOriginalPath(String originalPath) {
        this.originalPath = originalPath;
    }

    public String getPlayablePath() {
        return playablePath;
    }

    public void setPlayablePath(String playablePath) {
        this.playablePath = playablePath;
    }

    public Double getDurationSec() {
        return durationSec;
    }

    public void setDurationSec(Double durationSec) {
        this.durationSec = durationSec;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }
}
