package com.videosearch.support;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Empties all tables, for tests whose work is committed (background processing, web
 * requests) and therefore cannot simply be rolled back. Refuses to touch any database
 * other than videosearch_test.
 */
public final class DatabaseCleaner {

    private DatabaseCleaner() {
    }

    public static void clean(JdbcTemplate jdbc) {
        String database = jdbc.queryForObject("SELECT current_database()", String.class);
        if (!"videosearch_test".equals(database)) {
            throw new IllegalStateException("Refusing to empty database " + database);
        }
        jdbc.execute("TRUNCATE frames, search_history, processing_jobs, videos, users RESTART IDENTITY CASCADE");
    }
}
