package com.videosearch;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the whole application against the local PostgreSQL database (password from
 * backend/.env) and checks that pgvector is available in it.
 */
@SpringBootTest
class BackendApplicationTests {

    @Autowired
    private DataSource dataSource;

    @Test
    void contextLoads() {
        assertThat(dataSource).isNotNull();
    }

    @Test
    void databaseHasThePgvectorExtension() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector");
        String version = jdbc.queryForObject(
                "SELECT extversion FROM pg_extension WHERE extname = 'vector'", String.class);
        assertThat(version).isEqualTo("0.8.6");
        Double distance = jdbc.queryForObject(
                "SELECT CAST('[1,0]' AS vector) <=> CAST('[0,1]' AS vector)", Double.class);
        assertThat(distance).isEqualTo(1.0);
    }
}
