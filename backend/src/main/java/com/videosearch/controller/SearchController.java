package com.videosearch.controller;

import com.videosearch.dto.HistoryResponse;
import com.videosearch.dto.SearchRequest;
import com.videosearch.dto.SearchResponse;
import com.videosearch.service.SearchService;
import com.videosearch.service.TestUserProvider;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Search with text, and the search history (DESIGN.md 10.6). */
@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final SearchService search;
    private final TestUserProvider currentUser;

    public SearchController(SearchService search, TestUserProvider currentUser) {
        this.search = search;
        this.currentUser = currentUser;
    }

    @PostMapping
    public SearchResponse search(@RequestBody SearchRequest request) {
        return search.searchText(currentUser.currentUserId(), request);
    }

    @GetMapping("/history")
    public List<HistoryResponse> history() {
        return search.history(currentUser.currentUserId());
    }
}
