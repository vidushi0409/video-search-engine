package com.videosearch.controller;

import com.videosearch.dto.UploadResponse;
import com.videosearch.dto.VideoResponse;
import com.videosearch.service.TestUserProvider;
import com.videosearch.service.VideoService;
import java.net.URI;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The video REST API (DESIGN.md 10.6). More endpoints follow in later steps. */
@RestController
@RequestMapping("/api/videos")
public class VideoController {

    private final VideoService videos;
    private final TestUserProvider currentUser;

    public VideoController(VideoService videos, TestUserProvider currentUser) {
        this.videos = videos;
        this.currentUser = currentUser;
    }

    /** Upload: multipart form with file, and optional title and tags. Answers 201 Created. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> upload(@RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "tags", required = false) String tags) {
        UploadResponse created = videos.upload(currentUser.currentUserId(), file, title, tags);
        return ResponseEntity.created(URI.create("/api/videos/" + created.videoId())).body(created);
    }

    /** The current user's videos with their processing status. */
    @GetMapping
    public List<VideoResponse> library() {
        return videos.library(currentUser.currentUserId());
    }
}
