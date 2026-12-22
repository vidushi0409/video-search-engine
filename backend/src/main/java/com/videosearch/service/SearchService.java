package com.videosearch.service;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.ClipResponse;
import com.videosearch.dto.FrameMatch;
import com.videosearch.dto.FrameSearchFilter;
import com.videosearch.dto.HistoryResponse;
import com.videosearch.dto.SearchRequest;
import com.videosearch.dto.SearchResponse;
import com.videosearch.entity.QueryType;
import com.videosearch.entity.SearchHistory;
import com.videosearch.exception.BadRequestException;
import com.videosearch.exception.PayloadTooLargeException;
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.SearchHistoryRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.security.CurrentUser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * A search from start to finish (DESIGN.md 2.3, 10.2): query embedding from the AI service,
 * the closest frames of the user's own videos, clips, and an entry in the search history.
 */
@Service
public class SearchService {

    public static final int MAX_QUERY_CHARS = 500;      // the AI service's limit
    public static final int DEFAULT_TOP_K = 10;
    public static final int MAX_TOP_K = 50;
    /** How much of a photo's file name is kept in the history. */
    static final int MAX_PHOTO_NAME_CHARS = 200;

    private final AiServiceClient ai;
    private final ModelGuard modelGuard;
    private final FrameRepository frames;
    private final SearchHistoryRepository history;
    private final UserRepository users;
    private final AppProperties.Search settings;
    private final ZoneId zone = ZoneId.systemDefault();

    public SearchService(AiServiceClient ai, ModelGuard modelGuard, FrameRepository frames,
            SearchHistoryRepository history, UserRepository users, AppProperties props) {
        this.ai = ai;
        this.modelGuard = modelGuard;
        this.frames = frames;
        this.history = history;
        this.users = users;
        this.settings = props.search();
    }

    public SearchResponse searchText(CurrentUser user, SearchRequest request) {
        String query = request.query() == null ? "" : request.query().strip();
        if (query.isEmpty()) {
            throw new BadRequestException("Type something to search for.");
        }
        if (query.length() > MAX_QUERY_CHARS) {
            throw new BadRequestException("A query can be at most " + MAX_QUERY_CHARS + " characters.");
        }
        return search(user, QueryType.TEXT, query, () -> ai.embedText(query), settings.minTextScore(), request);
    }

    /**
     * Search with a photo: the same search, with the photo's embedding and min-image-score
     * (a photo is compared picture to picture, so its scores are on another scale than text).
     * The photo itself is not stored; the history keeps its file name.
     */
    public SearchResponse searchImage(CurrentUser user, MultipartFile photo, SearchRequest filters) {
        if (photo == null || photo.isEmpty()) {
            throw new BadRequestException("Choose a photo to search with.");
        }
        if (photo.getSize() > AiServiceClient.MAX_PHOTO_BYTES) {
            throw new PayloadTooLargeException("A photo can be at most 10 MB.");
        }
        byte[] bytes = bytes(photo);
        return search(user, QueryType.IMAGE, photoName(photo.getOriginalFilename()),
                () -> ai.embedImage(bytes), settings.minImageScore(), filters);
    }

    private SearchResponse search(CurrentUser user, QueryType type, String historyText, Supplier<float[]> embed,
            double minScore, SearchRequest request) {
        int topK = topK(request.topK());
        FrameSearchFilter filter = filter(user.ownerScope(), request);

        long started = System.nanoTime();
        modelGuard.check();                         // the query must come from the frames' model
        float[] embedding = embed.get();
        List<FrameMatch> hits = frames.search(embedding, filter, FrameRepository.MAX_RESULTS);
        List<ClipBuilder.Clip> clips = ClipBuilder.build(hits, topK, settings.clipMargin(),
                settings.clipGapSeconds(), settings.clipMaxSeconds(), minScore);
        long latencyMs = (System.nanoTime() - started) / 1_000_000;

        history.save(new SearchHistory(users.getReferenceById(user.id()), type, historyText,
                clips.size(), (int) Math.min(Integer.MAX_VALUE, latencyMs)));
        return new SearchResponse(latencyMs, clips.isEmpty(), clips.stream().map(SearchService::toResponse).toList());
    }

    /** "C:\photos\car.jpg" (some browsers send the full path) gives "car.jpg"; no name gives null. */
    static String photoName(String original) {
        if (original == null) {
            return null;
        }
        String name = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1)
                .replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            return null;
        }
        return name.length() > MAX_PHOTO_NAME_CHARS ? name.substring(0, MAX_PHOTO_NAME_CHARS) : name;
    }

    private static byte[] bytes(MultipartFile photo) {
        try {
            return photo.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the uploaded photo", e);
        }
    }

    @Transactional(readOnly = true)
    public List<HistoryResponse> history(long userId) {
        return history.findTop20ByUserIdOrderBySearchedAtDescIdDesc(userId).stream()
                .map(HistoryResponse::of).toList();
    }

    private static int topK(Integer requested) {
        int k = requested == null ? DEFAULT_TOP_K : requested;
        if (k < 1 || k > MAX_TOP_K) {
            throw new BadRequestException("The number of results must be 1 to " + MAX_TOP_K + ".");
        }
        return k;
    }

    /** Dates are whole days in the server's time zone: "to 5 March" includes all of 5 March. */
    private FrameSearchFilter filter(Long ownerId, SearchRequest r) {
        if (r.fromDate() != null && r.toDate() != null && r.fromDate().isAfter(r.toDate())) {
            throw new BadRequestException("The start date is after the end date.");
        }
        Instant from = r.fromDate() == null ? null : r.fromDate().atStartOfDay(zone).toInstant();
        Instant before = r.toDate() == null ? null : r.toDate().plusDays(1).atStartOfDay(zone).toInstant();
        return new FrameSearchFilter(ownerId, r.videoIds(), r.tag(), from, before);
    }

    private static ClipResponse toResponse(ClipBuilder.Clip clip) {
        FrameMatch best = clip.best();
        return new ClipResponse(best.videoId(), best.videoTitle(), clip.startSec(), clip.endSec(),
                Math.round(best.score() * 10000) / 10000.0, best.frameId(),
                "/api/frames/" + best.frameId() + "/thumbnail");
    }
}
