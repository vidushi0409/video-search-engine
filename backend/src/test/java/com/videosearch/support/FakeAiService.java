package com.videosearch.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A stand-in for the Python AI service, on a free local port, with answers in the real
 * format. Tests can change the model it reports, make a chunk fail, and see which chunks
 * were asked for. Each chunk gets one frame every 10 s, so a 150 s video gives 15 frames.
 */
public class FakeAiService implements AutoCloseable {

    public static final String B16 = "hf-hub:timm/ViT-B-16-SigLIP2";
    public static final String B32 = "hf-hub:timm/ViT-B-32-SigLIP2-256";

    public volatile String model;
    public volatile double durationSec;
    /** A chunk starting at this second gets a 422 error, like a broken video part. */
    public volatile Double failChunkAt;
    /** After this many chunks, /health reports B/32 (as if restarted with another model). */
    public volatile Integer switchToB32AfterChunks;
    public final List<Double> chunkStarts = new CopyOnWriteArrayList<>();
    public final AtomicInteger prepareCalls = new AtomicInteger();

    private final HttpServer server;

    public FakeAiService() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/health", this::health);
        server.createContext("/prepare-video", this::prepare);
        server.createContext("/process-chunk", this::chunk);
        server.createContext("/embed-text", this::embedText);
        server.createContext("/embed-image", this::embedImage);
        server.start();
        reset();
    }

    public void reset() {
        model = B16;
        durationSec = 150;
        failChunkAt = null;
        switchToB32AfterChunks = null;
        chunkStarts.clear();
        prepareCalls.set(0);
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void health(HttpExchange ex) throws IOException {
        Integer switchAfter = switchToB32AfterChunks;
        String reported = switchAfter != null && chunkStarts.size() >= switchAfter ? B32 : model;
        send(ex, 200, "{\"status\":\"ok\",\"model\":\"" + reported
                + "\",\"device\":\"cpu\",\"embed_dim\":768,\"model_loaded\":true}");
    }

    private void prepare(HttpExchange ex) throws IOException {
        String body = read(ex);
        prepareCalls.incrementAndGet();
        String path = text(body, "video_path");
        send(ex, 200, "{\"playable_path\":\"" + path + "\",\"duration_sec\":" + durationSec
                + ",\"converted\":false}");
    }

    private void chunk(HttpExchange ex) throws IOException {
        String body = read(ex);
        long videoId = (long) number(body, "video_id");
        double start = number(body, "start_sec");
        double end = number(body, "end_sec");
        chunkStarts.add(start);
        if (failChunkAt != null && failChunkAt == start) {
            send(ex, 422, "{\"detail\":\"ffmpeg failed: decoder broke at " + (int) start + " s\"}");
            return;
        }
        StringBuilder frames = new StringBuilder();
        int kept = 0;
        for (double t = start; t < end; t += 10) {
            if (kept++ > 0) {
                frames.append(',');
            }
            frames.append(String.format(Locale.ROOT,
                    "{\"start_sec\":%.1f,\"end_sec\":%.1f,\"thumbnail_path\":\"thumbnails/%d/%06d.jpg\",\"embedding\":%s}",
                    t, Math.min(t + 10, end), videoId, (int) t, axis((int) t % 768)));
        }
        send(ex, 200, "{\"frames_sampled\":" + Math.round(end - start) + ",\"frames_kept\":" + kept
                + ",\"frames\":[" + frames + "]}");
    }

    /**
     * "axis 60" gives a vector pointing along axis 60, so it matches the fake frame at 60 s
     * exactly (score 1) and every other frame not at all (score 0). "crash" gives a 500.
     */
    private void embedText(HttpExchange ex) throws IOException {
        String text = text(read(ex), "text");
        if (text.contains("crash")) {
            send(ex, 500, "{\"detail\":\"model crashed\"}");
            return;
        }
        Matcher m = Pattern.compile("axis (\\d+)").matcher(text);
        int axis = m.find() ? Integer.parseInt(m.group(1)) % 768 : 0;
        send(ex, 200, "{\"embedding\":" + axis(axis) + ",\"dim\":768}");
    }

    /**
     * Like Python: the photo must come as the multipart field "file" (else 422 "Field
     * required"), and a file that is not a picture gives 400. The photo's bytes decide the
     * answer the same way as embed-text: "axis 60" points along axis 60, "crash" gives a 500,
     * and "not a picture" gives the 400.
     */
    private void embedImage(HttpExchange ex) throws IOException {
        String body = new String(read(ex).getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
        if (!body.contains("name=\"file\"; filename=")) {
            send(ex, 422, "{\"detail\":[{\"loc\":[\"body\",\"file\"],\"msg\":\"Field required\"}]}");
            return;
        }
        if (body.contains("not a picture")) {
            send(ex, 400, "{\"detail\":\"File is not a readable image\"}");
            return;
        }
        if (body.contains("crash")) {
            send(ex, 500, "{\"detail\":\"model crashed\"}");
            return;
        }
        Matcher m = Pattern.compile("axis (\\d+)").matcher(body);
        int axis = m.find() ? Integer.parseInt(m.group(1)) % 768 : 0;
        send(ex, 200, "{\"embedding\":" + axis(axis) + ",\"dim\":768}");
    }

    private static String axis(int index) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 768; i++) {
            sb.append(i == 0 ? "" : ",").append(i == index ? "1.0" : "0.0");
        }
        return sb.append(']').toString();
    }

    /**
     * Like uvicorn, which drops the body of a request that asks to upgrade to HTTP/2 (h2c):
     * answer 422 "Field required", so a client that sends the upgrade fails here too.
     */
    private static String read(HttpExchange ex) throws IOException {
        if (ex.getRequestHeaders().containsKey("Upgrade")) {
            ex.getRequestBody().readAllBytes();
            return "{}";
        }
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static double number(String json, String field) {
        Matcher m = Pattern.compile("\"" + field + "\"\\s*:\\s*([-0-9.eE+]+)").matcher(json);
        if (!m.find()) {
            throw new IllegalArgumentException("No " + field + " in " + json);
        }
        return Double.parseDouble(m.group(1));
    }

    private static String text(String json, String field) {
        Matcher m = Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        if (!m.find()) {
            throw new IllegalArgumentException("No " + field + " in " + json);
        }
        return m.group(1);
    }

    private static void send(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
