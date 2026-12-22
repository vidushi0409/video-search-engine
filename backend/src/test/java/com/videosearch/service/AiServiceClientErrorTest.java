package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.videosearch.config.AppProperties;
import com.videosearch.exception.AiServiceException;
import com.videosearch.exception.BadRequestException;
import com.videosearch.exception.PayloadTooLargeException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * What the client does when the AI service answers badly: every case must end as an exception
 * with a message a person can act on, never as wrong data. A tiny local HTTP server sends
 * whatever answer each test sets.
 */
class AiServiceClientErrorTest {

    private static HttpServer server;
    private static volatile int status;
    private static volatile String body;
    private static volatile long delayMs;
    private static final ExecutorService THREADS = Executors.newCachedThreadPool();
    /** Normal timeouts (10 s and more). */
    private static AiServiceClient client;
    /** A 500 ms read timeout, only for the timeout test. */
    private static AiServiceClient impatient;

    @BeforeAll
    static void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.setExecutor(THREADS);     // a slow answer must not hold up the next test's request
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        AppProperties props = new AppProperties("../storage", url, "m", 60, 1L << 30,
                new AppProperties.Search(0, 0, 0.03, 3, 30), new AppProperties.Jwt("", 120, false));
        client = new AiServiceClient(RestClient.builder(), props);
        Duration shortTimeout = Duration.ofMillis(500);
        impatient = new AiServiceClient(RestClient.builder(), props, shortTimeout, shortTimeout, shortTimeout);
    }

    @AfterAll
    static void stop() {
        server.stop(0);
        THREADS.shutdownNow();
    }

    private static void answer(int code, String json) {
        status = code;
        body = json;
        delayMs = 0;
    }

    private static String vector(int numbers) {
        // The shape Python sends: {"embedding": [...], "dim": 768}
        return "{\"embedding\": [" + String.join(",", Collections.nCopies(numbers, "0.01")) + "], \"dim\": " + numbers + "}";
    }

    @Test
    void aPhotoOverPythonsLimitBecomes413ForTheUser() {
        answer(413, "{\"detail\": \"Image is larger than 10 MB\"}");

        assertThatThrownBy(() -> client.embedImage(new byte[] {1}))
                .isInstanceOf(PayloadTooLargeException.class)
                .hasMessage("A photo can be at most 10 MB.");
    }

    @Test
    void aPhotoPythonCannotOpenIsTheUsersMistake() {
        answer(400, "{\"detail\": \"File is not a readable image\"}");

        assertThatThrownBy(() -> client.embedImage(new byte[] {1}))
                .isInstanceOf(BadRequestException.class)
                .hasMessageStartingWith("This file is not a picture that can be read.");
    }

    @Test
    void aCrashWhileEmbeddingAPhotoIsAnAiServiceProblem() {
        answer(500, "{\"detail\": \"CUDA out of memory\"}");

        assertThatThrownBy(() -> client.embedImage(new byte[] {1}))
                .isInstanceOf(AiServiceException.class)
                .hasMessage("The AI service refused embed-image (HTTP 500): CUDA out of memory");
    }

    @Test
    void anEmbeddingOfTheWrongSizeIsRefused() {
        answer(200, vector(767));
        assertThatThrownBy(() -> client.embedText("a red circle"))
                .isInstanceOf(AiServiceException.class)
                .hasMessage("The AI service returned an embedding of 767 numbers; expected 768.");

        answer(200, "{\"embedding\": null, \"dim\": 768}");
        assertThatThrownBy(() -> client.embedText("a red circle"))
                .hasMessage("The AI service returned an embedding of 0 numbers; expected 768.");

        answer(200, vector(768));
        assertThat(client.embedText("a red circle")).hasSize(768);
    }

    @Test
    void anEmptyAnswerIsRefused() {
        answer(200, "");

        assertThatThrownBy(() -> client.health())
                .isInstanceOf(AiServiceException.class)
                .hasMessage("The AI service sent an empty answer to health.");
    }

    @Test
    void anAnswerThatIsNotJsonIsRefused() {
        answer(200, "<html>proxy error</html>");

        assertThatThrownBy(() -> client.health())
                .isInstanceOf(AiServiceException.class)
                .hasMessageStartingWith("Could not read the AI service's answer to health:");
    }

    @Test
    void aSlowAnswerIsReportedAsATimeout() {
        answer(200, "{\"status\": \"ok\"}");
        delayMs = 1500;                                  // the read timeout in this test is 500 ms

        long started = System.nanoTime();
        assertThatThrownBy(() -> impatient.health())
                .isInstanceOf(AiServiceException.class)
                .hasMessage("The AI service did not answer health in time.");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(1400));
    }

    @Test
    void fastApiValidationErrorsAreListedTogether() {
        String body = """
                {"detail": [{"loc": ["body", "start_sec"], "msg": "Input should be a valid number"},
                            {"loc": ["body", "video_path"], "msg": "Field \\"video_path\\" required"}]}""";

        assertThat(AiServiceClient.detail(body)).isEqualTo(
                "invalid request: Input should be a valid number; Field \"video_path\" required");
    }

    @Test
    void aLongErrorBodyIsCutTo500Characters() {
        String body = "x".repeat(2000);

        assertThat(AiServiceClient.detail(body)).hasSize(503).endsWith("...");
        assertThat(AiServiceClient.detail("  ")).isEqualTo("no details");
        assertThat(AiServiceClient.detail(null)).isEqualTo("no details");
    }
}
