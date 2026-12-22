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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/** One past search of a user. For a photo search, queryText stays empty. */
@Entity
@Table(name = "search_history")
public class SearchHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "query_type", nullable = false, length = 10)
    private QueryType queryType;

    @Column(name = "query_text", columnDefinition = "text")
    private String queryText;

    @Column(name = "result_count")
    private Integer resultCount;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "searched_at", nullable = false, updatable = false)
    private Instant searchedAt;

    /** For JPA only. */
    protected SearchHistory() {
    }

    public SearchHistory(User user, QueryType queryType, String queryText, int resultCount,
            int latencyMs) {
        this.user = user;
        this.queryType = queryType;
        this.queryText = queryText;
        this.resultCount = resultCount;
        this.latencyMs = latencyMs;
    }

    @PrePersist
    void onCreate() {
        if (searchedAt == null) {
            searchedAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public QueryType getQueryType() {
        return queryType;
    }

    public String getQueryText() {
        return queryText;
    }

    public Integer getResultCount() {
        return resultCount;
    }

    public Integer getLatencyMs() {
        return latencyMs;
    }

    public Instant getSearchedAt() {
        return searchedAt;
    }
}
