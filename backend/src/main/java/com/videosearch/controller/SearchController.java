package com.videosearch.controller;

import com.videosearch.dto.HistoryResponse;
import com.videosearch.dto.SearchRequest;
import com.videosearch.dto.SearchResponse;
import com.videosearch.security.CurrentUser;
import com.videosearch.service.SearchService;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Search with text or a photo, and the search history (DESIGN.md 10.6). */
@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final SearchService search;

    public SearchController(SearchService search) {
        this.search = search;
    }

    @PostMapping
    public SearchResponse search(@AuthenticationPrincipal CurrentUser user, @RequestBody SearchRequest request) {
        return search.searchText(user, request);
    }

    /**
     * Search with a photo: a multipart form with the photo in "file" and the same optional
     * filters as text search, e.g. videoIds=12&videoIds=15&tag=cars&fromDate=2026-12-01&topK=5.
     */
    @PostMapping(path = "/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SearchResponse searchImage(@AuthenticationPrincipal CurrentUser user,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) List<Long> videoIds,
            @RequestParam(required = false) String tag,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) Integer topK) {
        return search.searchImage(user, file,
                new SearchRequest(null, videoIds, tag, fromDate, toDate, topK));
    }

    @GetMapping("/history")
    public List<HistoryResponse> history(@AuthenticationPrincipal CurrentUser user) {
        return search.history(user.id());
    }
}
