package com.videosearch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the whole application against the test database. Starting at all already proves
 * two things: Flyway ran V1__init.sql, and Hibernate's "validate" found every entity field
 * in the tables with a matching type. The tests below check the schema itself.
 */
@DatabaseTest
class BackendApplicationTests {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void flywayAppliedTheFirstMigration() {
        List<String> applied = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                String.class);
        assertThat(applied).contains("1");
    }

    @Test
    void allFiveTablesExist() {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'
                ORDER BY table_name
                """, String.class);
        assertThat(tables).containsExactly(
                "frames", "processing_jobs", "search_history", "users", "videos");
    }

    @Test
    void pgvectorIsInstalledAndEmbeddingsHave768Numbers() {
        String version = jdbc.queryForObject(
                "SELECT extversion FROM pg_extension WHERE extname = 'vector'", String.class);
        assertThat(version).isEqualTo("0.8.6");
        String type = jdbc.queryForObject("""
                SELECT format_type(atttypid, atttypmod) FROM pg_attribute
                WHERE attrelid = 'frames'::regclass AND attname = 'embedding'
                """, String.class);
        assertThat(type).isEqualTo("vector(768)");
    }

    @Test
    void embeddingsHaveAnHnswCosineIndex() {
        String definition = jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_frames_embedding'",
                String.class);
        assertThat(definition).contains("USING hnsw (embedding vector_cosine_ops)");
    }
}
