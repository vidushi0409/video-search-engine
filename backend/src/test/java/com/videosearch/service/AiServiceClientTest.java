package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.AiHealth;
import com.videosearch.dto.ChunkResult;
import com.videosearch.dto.PreparedVideo;
import com.videosearch.exception.AiServiceException;
import com.videosearch.support.FakeAiService;
import java.io.IOException;
import java.net.ServerSocket;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** The client against a fake AI service on a real local port: no Spring, no database. */
class AiServiceClientTest {

    private static final FakeAiService FAKE = new FakeAiService();

    @AfterAll
    static void stop() {
        FAKE.close();
    }

    @BeforeEach
    void reset() {
        FAKE.reset();
    }

    static AiServiceClient clientFor(String url) {
        AppProperties props = new AppProperties("../storage", url, FakeAiService.B16, 60, 1L << 30,
                new AppProperties.Search(0, 0, 0.03, 3, 30), new AppProperties.Jwt("", 120, false));
        return new AiServiceClient(RestClient.builder(), props);
    }

    @Test
    void readsHealth() {
        AiHealth health = clientFor(FAKE.url()).health();

        assertThat(health.model()).isEqualTo(FakeAiService.B16);
        assertThat(health.embedDim()).isEqualTo(768);
        assertThat(health.modelLoaded()).isTrue();
    }

    @Test
    void readsAPreparedVideo() {
        PreparedVideo prepared = clientFor(FAKE.url()).prepareVideo("videos/3/original.mp4");

        assertThat(prepared.playablePath()).isEqualTo("videos/3/original.mp4");
        assertThat(prepared.durationSec()).isEqualTo(150.0);
        assertThat(prepared.converted()).isFalse();
    }

    @Test
    void readsAChunkWithItsEmbeddings() {
        ChunkResult result = clientFor(FAKE.url()).processChunk(3, "videos/3/p.mp4", 60, 120);

        assertThat(result.framesSampled()).isEqualTo(60);
        assertThat(result.frames()).hasSize(6);
        ChunkResult.Frame first = result.frames().get(0);
        assertThat(first.startSec()).isEqualTo(60.0);
        assertThat(first.thumbnailPath()).isEqualTo("thumbnails/3/000060.jpg");
        assertThat(first.embedding()).hasSize(768);
        assertThat(first.embedding()[60]).isEqualTo(1.0f);
        assertThat(FAKE.chunkStarts).containsExactly(60.0);
    }

    @Test
    void aRefusalCarriesPythonsReason() {
        FAKE.failChunkAt = 0.0;

        assertThatThrownBy(() -> clientFor(FAKE.url()).processChunk(3, "videos/3/p.mp4", 0, 60))
                .isInstanceOf(AiServiceException.class)
                .hasMessageContaining("HTTP 422")
                .hasMessageContaining("ffmpeg failed: decoder broke at 0 s");
    }

    @Test
    void aStoppedServiceGivesAClearMessage() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();       // nothing listens here once it is closed
        }

        assertThatThrownBy(() -> clientFor("http://127.0.0.1:" + freePort).health())
                .isInstanceOf(AiServiceException.class)
                .hasMessageContaining("is not reachable. Is it running?");
    }

    @Test
    void detailIsTakenFromFastApiErrors() {
        assertThat(AiServiceClient.detail("{\"detail\":\"File not found: \\\"x.mp4\\\"\"}"))
                .isEqualTo("File not found: \"x.mp4\"");
        assertThat(AiServiceClient.detail("{\"detail\":[{\"type\":\"missing\",\"loc\":[\"body\"],\"msg\":\"Field required\",\"input\":null}]}"))
                .isEqualTo("invalid request: Field required");
        assertThat(AiServiceClient.detail("Internal Server Error")).isEqualTo("Internal Server Error");
        assertThat(AiServiceClient.detail("")).isEqualTo("no details");
    }
}
