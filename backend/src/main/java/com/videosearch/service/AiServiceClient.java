package com.videosearch.service;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.AiHealth;
import com.videosearch.dto.ChunkResult;
import com.videosearch.dto.Embedding;
import com.videosearch.dto.NewFrame;
import com.videosearch.dto.PreparedVideo;
import com.videosearch.exception.AiServiceException;
import com.videosearch.exception.BadRequestException;
import com.videosearch.exception.PayloadTooLargeException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Calls the Python AI service over REST (DESIGN.md 8.5). Every failure becomes an
 * AiServiceException with a message a person can act on, e.g. "The AI service at
 * http://127.0.0.1:8000 is not reachable. Is it running?".
 */
@Component
public class AiServiceClient {

    /** Giving up on connecting: the service runs on this computer, so this is quick. */
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    /** /health and /embed-text take well under a second once the service is up. */
    static final Duration QUICK_TIMEOUT = Duration.ofSeconds(10);
    /** One chunk: up to 60 frames at about 0.4 s each on this laptop, plus a big margin. */
    static final Duration CHUNK_TIMEOUT = Duration.ofMinutes(10);
    /** Converting a long phone video to MP4 on a CPU can take many minutes. */
    static final Duration PREPARE_TIMEOUT = Duration.ofMinutes(60);

    /** The largest photo the AI service accepts (MAX_IMAGE_BYTES in ai-service/app/main.py). */
    public static final long MAX_PHOTO_BYTES = 10L * 1024 * 1024;

    private static final Pattern DETAIL = Pattern.compile("\"detail\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    /** FastAPI validation errors are a list of {"loc": [...], "msg": "..."}. */
    private static final Pattern MSG = Pattern.compile("\"msg\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    private final String baseUrl;
    private final RestClient quick;
    private final RestClient chunks;
    private final RestClient prepare;

    /**
     * Spring Boot 4 only provides a ready-made RestClient.Builder with its separate
     * spring-boot-restclient module; RestClient.builder() from spring-web, already in the
     * project, finds the JSON library by itself, so no extra dependency is needed.
     */
    @Autowired
    public AiServiceClient(AppProperties props) {
        this(RestClient.builder(), props);
    }

    AiServiceClient(RestClient.Builder builder, AppProperties props) {
        this(builder, props, QUICK_TIMEOUT, CHUNK_TIMEOUT, PREPARE_TIMEOUT);
    }

    /** Tests give short read timeouts here, so "did not answer in time" is checked in a second. */
    AiServiceClient(RestClient.Builder builder, AppProperties props, Duration quickTimeout,
            Duration chunkTimeout, Duration prepareTimeout) {
        this.baseUrl = props.aiServiceUrl();
        this.quick = client(builder, quickTimeout);
        this.chunks = client(builder, chunkTimeout);
        this.prepare = client(builder, prepareTimeout);
    }

    private RestClient client(RestClient.Builder builder, Duration readTimeout) {
        // HTTP/1.1: by default Java's client tries to upgrade plain http to HTTP/2 ("Upgrade:
        // h2c"), which uvicorn does not support; it then drops the request body.
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(readTimeout);
        return builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public AiHealth health() {
        return call("health", () -> quick.get().uri("/health").retrieve().body(AiHealth.class));
    }

    /** The embedding of a text query, checked to have 768 numbers. */
    public float[] embedText(String text) {
        Embedding result = call("embed-text", () -> quick.post().uri("/embed-text")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("text", text))
                .retrieve().body(Embedding.class));
        return checked(result);
    }

    /**
     * The embedding of a photo, sent as the multipart field "file" like a browser upload. A file
     * Python cannot open as a picture is the user's mistake, so it becomes a 400 answer, not a
     * 503 "AI service problem". The user's file name is not sent: Python does not need it.
     */
    public float[] embedImage(byte[] photo) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(photo) {
            @Override
            public String getFilename() {
                return "photo";      // without a file name the part would not be sent as a file
            }
        });
        Embedding result = call("embed-image", () -> {
            try {
                return quick.post().uri("/embed-image")
                        .contentType(MediaType.MULTIPART_FORM_DATA)
                        .body(form)
                        .retrieve().body(Embedding.class);
            } catch (HttpClientErrorException e) {
                if (e.getStatusCode().value() == 400) {
                    throw new BadRequestException("This file is not a picture that can be read. "
                            + "Use a JPG, PNG or WebP photo.");
                }
                if (e.getStatusCode().value() == 413) {
                    throw new PayloadTooLargeException("A photo can be at most 10 MB.");
                }
                throw e;         // anything else is an AI-service problem (503)
            }
        });
        return checked(result);
    }

    private static float[] checked(Embedding result) {
        if (result.embedding() == null || result.embedding().length != NewFrame.EMBEDDING_DIMENSIONS) {
            throw new AiServiceException("The AI service returned an embedding of "
                    + (result.embedding() == null ? 0 : result.embedding().length)
                    + " numbers; expected " + NewFrame.EMBEDDING_DIMENSIONS + ".");
        }
        return result.embedding();
    }

    /** Reads the duration and converts the video to a browser-playable MP4 if needed. */
    public PreparedVideo prepareVideo(String videoPath) {
        return call("prepare-video", () -> prepare.post().uri("/prepare-video")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("video_path", videoPath))
                .retrieve().body(PreparedVideo.class));
    }

    /** Frames, thumbnails and embeddings for [startSec, endSec) of one video. */
    public ChunkResult processChunk(long videoId, String videoPath, double startSec, double endSec) {
        return call("process-chunk", () -> chunks.post().uri("/process-chunk")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("video_id", videoId, "video_path", videoPath,
                        "start_sec", startSec, "end_sec", endSec))
                .retrieve().body(ChunkResult.class));
    }

    private <T> T call(String endpoint, Supplier<T> request) {
        try {
            T body = request.get();
            if (body == null) {
                throw new AiServiceException("The AI service sent an empty answer to " + endpoint + ".");
            }
            return body;
        } catch (RestClientResponseException e) {
            // Python answered with an error code; its "detail" says why.
            throw new AiServiceException("The AI service refused " + endpoint + " (HTTP "
                    + e.getStatusCode().value() + "): " + detail(e.getResponseBodyAsString()), e);
        } catch (ResourceAccessException e) {
            if (hasCause(e, HttpTimeoutException.class)) {
                throw new AiServiceException("The AI service did not answer " + endpoint
                        + " in time.", e);
            }
            throw new AiServiceException("The AI service at " + baseUrl
                    + " is not reachable. Is it running?", e);
        } catch (RestClientException e) {
            throw new AiServiceException("Could not read the AI service's answer to "
                    + endpoint + ": " + e.getMessage(), e);
        }
    }

    /** The "detail" text of a FastAPI error, or the start of the body if there is none. */
    static String detail(String body) {
        if (body == null || body.isBlank()) {
            return "no details";
        }
        Matcher m = DETAIL.matcher(body);
        Matcher msg = MSG.matcher(body);
        String text;
        if (m.find()) {
            text = unescape(m.group(1));
        } else if (msg.find()) {
            StringBuilder all = new StringBuilder("invalid request: ").append(unescape(msg.group(1)));
            while (msg.find()) {
                all.append("; ").append(unescape(msg.group(1)));
            }
            text = all.toString();
        } else {
            text = body;
        }
        return text.length() > 500 ? text.substring(0, 500) + "..." : text;
    }

    private static String unescape(String json) {
        return json.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static boolean hasCause(Throwable e, Class<? extends Throwable> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }
}
