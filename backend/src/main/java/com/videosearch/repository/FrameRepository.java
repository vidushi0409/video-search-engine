package com.videosearch.repository;

import com.pgvector.PGvector;
import com.videosearch.dto.FrameMatch;
import com.videosearch.dto.FrameSearchFilter;
import com.videosearch.dto.NewFrame;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The frames table, in plain JDBC (DESIGN.md 9.2): fast batch inserts per chunk and the
 * vector similarity search. JPA is not used here because a frame is never edited, and
 * Hibernate would load and track 768 numbers per row for nothing.
 */
@Repository
public class FrameRepository {

    /** The most frames one search returns. hnsw.ef_search must be at least this. */
    public static final int MAX_RESULTS = 200;

    private static final String INSERT = """
            INSERT INTO frames (video_id, start_sec, end_sec, thumbnail_path, embedding)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final RowMapper<FrameMatch> MATCH = (rs, row) -> new FrameMatch(
            rs.getLong("id"), rs.getLong("video_id"), rs.getString("title"),
            rs.getDouble("start_sec"), rs.getDouble("end_sec"),
            rs.getString("thumbnail_path"), rs.getDouble("score"));

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public FrameRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.jdbc = jdbc;
        this.named = named;
    }

    /** Inserts all frames of one chunk in one round trip. Returns how many were stored. */
    public int insertAll(long videoId, List<NewFrame> frames) {
        if (frames.isEmpty()) {
            return 0;
        }
        jdbc.batchUpdate(INSERT, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                NewFrame frame = frames.get(i);
                ps.setLong(1, videoId);
                ps.setDouble(2, frame.startSec());
                ps.setDouble(3, frame.endSec());
                ps.setString(4, frame.thumbnailPath());
                ps.setObject(5, new PGvector(frame.embedding()));
            }

            @Override
            public int getBatchSize() {
                return frames.size();
            }
        });
        return frames.size();
    }

    /**
     * Deletes the frames of one chunk: start_sec in [startSec, endSec). Running this before
     * inserting a chunk makes processing the same chunk twice safe (no duplicates).
     */
    public int deleteRange(long videoId, double startSec, double endSec) {
        return jdbc.update(
                "DELETE FROM frames WHERE video_id = ? AND start_sec >= ? AND start_sec < ?",
                videoId, startSec, endSec);
    }

    /** The thumbnail of a frame, only if its video belongs to ownerId (null: any owner, for an ADMIN). */
    public Optional<String> findThumbnailPath(long frameId, Long ownerId) {
        List<String> paths = ownerId == null
                ? jdbc.queryForList("SELECT thumbnail_path FROM frames WHERE id = ?", String.class, frameId)
                : jdbc.queryForList("""
                        SELECT f.thumbnail_path FROM frames f JOIN videos v ON v.id = f.video_id
                        WHERE f.id = ? AND v.owner_id = ?
                        """, String.class, frameId, ownerId);
        return paths.stream().findFirst();
    }

    public long countByVideo(long videoId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM frames WHERE video_id = ?", Long.class, videoId);
        return count == null ? 0 : count;
    }

    /**
     * The frames most similar to the query embedding, best first, that pass the filter.
     *
     * <p>Runs in one transaction because SET LOCAL only lasts until the transaction ends.
     * ef_search = 200 makes the HNSW index look at 200 candidates instead of 40, and
     * iterative_scan (needed on pgvector 0.8) makes it keep looking when the filter throws
     * candidates away, so a user with few frames among many still gets their matches.
     */
    @Transactional(readOnly = true)
    public List<FrameMatch> search(float[] query, FrameSearchFilter filter, int limit) {
        if (query.length != NewFrame.EMBEDDING_DIMENSIONS) {
            throw new IllegalArgumentException("Query embedding has " + query.length
                    + " numbers, expected " + NewFrame.EMBEDDING_DIMENSIONS);
        }
        if (limit < 1 || limit > MAX_RESULTS) {
            throw new IllegalArgumentException("limit must be 1 to " + MAX_RESULTS);
        }
        jdbc.execute("SET LOCAL hnsw.ef_search = " + MAX_RESULTS);
        jdbc.execute("SET LOCAL hnsw.iterative_scan = strict_order");

        // Only fixed SQL text is added here; every user value goes in as a parameter.
        StringBuilder sql = new StringBuilder("""
                SELECT f.id, f.video_id, v.title, f.start_sec, f.end_sec, f.thumbnail_path,
                       1 - (f.embedding <=> CAST(:query AS vector)) AS score
                FROM frames f
                JOIN videos v ON v.id = f.video_id
                WHERE TRUE
                """);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("query", new PGvector(query))
                .addValue("limit", limit);
        if (filter.ownerId() != null) {
            sql.append("  AND v.owner_id = :ownerId\n");
            params.addValue("ownerId", filter.ownerId());
        }
        if (!filter.videoIds().isEmpty()) {
            sql.append("  AND v.id IN (:videoIds)\n");
            params.addValue("videoIds", filter.videoIds());
        }
        if (filter.tag() != null) {
            sql.append("  AND v.tags ILIKE :tag\n");
            params.addValue("tag", "%" + escapeLike(filter.tag()) + "%");
        }
        if (filter.uploadedFrom() != null) {
            sql.append("  AND v.uploaded_at >= :uploadedFrom\n");
            params.addValue("uploadedFrom",
                    OffsetDateTime.ofInstant(filter.uploadedFrom(), ZoneOffset.UTC));
        }
        if (filter.uploadedBefore() != null) {
            sql.append("  AND v.uploaded_at < :uploadedBefore\n");
            params.addValue("uploadedBefore",
                    OffsetDateTime.ofInstant(filter.uploadedBefore(), ZoneOffset.UTC));
        }
        sql.append("ORDER BY f.embedding <=> CAST(:query AS vector)\nLIMIT :limit");
        return named.query(sql.toString(), params, MATCH);
    }

    /** Makes % and _ in a tag match themselves instead of acting as LIKE wildcards. */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
