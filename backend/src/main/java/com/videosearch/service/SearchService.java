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
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.SearchHistoryRepository;
import com.videosearch.repository.UserRepository;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A search from start to finish (DESIGN.md 2.3, 10.2): query embedding from the AI service,
 * the closest frames of the user's own videos, clips, and an entry in the search history.
 */
@Service
public class SearchService {

    public static final int MAX_QUERY_CHARS = 500;      // the AI service's limit
    public static final int DEFAULT_TOP_K = 10;
    public static final int MAX_TOP_K = 50;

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

    public SearchResponse searchText(long userId, SearchRequest request) {
        String query = request.query() == null ? "" : request.query().strip();
        if (query.isEmpty()) {
            throw new BadRequestException("Type something to search for.");
        }
        if (query.length() > MAX_QUERY_CHARS) {
            throw new BadRequestException("A query can be at most " + MAX_QUERY_CHARS + " characters.");
        }
        int topK = topK(request.topK());
        FrameSearchFilter filter = filter(userId, request);

        long started = System.nanoTime();
        modelGuard.check();                         // the query must come from the frames' model
        float[] embedding = ai.embedText(query);
        List<FrameMatch> hits = frames.search(embedding, filter, FrameRepository.MAX_RESULTS);
        List<ClipBuilder.Clip> clips = ClipBuilder.build(hits, topK, settings.clipMargin(),
                settings.clipGapSeconds(), settings.clipMaxSeconds(), settings.minTextScore());
        long latencyMs = (System.nanoTime() - started) / 1_000_000;

        history.save(new SearchHistory(users.getReferenceById(userId), QueryType.TEXT, query,
                clips.size(), (int) Math.min(Integer.MAX_VALUE, latencyMs)));
        return new SearchResponse(latencyMs, clips.isEmpty(), clips.stream().map(SearchService::toResponse).toList());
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
    private FrameSearchFilter filter(long userId, SearchRequest r) {
        if (r.fromDate() != null && r.toDate() != null && r.fromDate().isAfter(r.toDate())) {
            throw new BadRequestException("The start date is after the end date.");
        }
        Instant from = r.fromDate() == null ? null : r.fromDate().atStartOfDay(zone).toInstant();
        Instant before = r.toDate() == null ? null : r.toDate().plusDays(1).atStartOfDay(zone).toInstant();
        return new FrameSearchFilter(userId, r.videoIds(), r.tag(), from, before);
    }

    private static ClipResponse toResponse(ClipBuilder.Clip clip) {
        FrameMatch best = clip.best();
        return new ClipResponse(best.videoId(), best.videoTitle(), clip.startSec(), clip.endSec(),
                Math.round(best.score() * 10000) / 10000.0, best.frameId(),
                "/api/frames/" + best.frameId() + "/thumbnail");
    }
}
