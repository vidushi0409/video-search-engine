package com.videosearch;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** Starts the whole application. Needs PostgreSQL with pgvector, which arrives in step 2.2. */
@SpringBootTest
@Disabled("Needs PostgreSQL with pgvector; enabled in step 2.2")
class BackendApplicationTests {

    @Test
    void contextLoads() {
    }
}
