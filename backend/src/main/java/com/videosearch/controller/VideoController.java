package com.videosearch.controller;

import com.videosearch.dto.UploadResponse;
import com.videosearch.dto.VideoUpdateRequest;
import com.videosearch.dto.VideoResponse;
import com.videosearch.security.CurrentUser;
import com.videosearch.service.VideoService;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The video REST API (DESIGN.md 10.6). More endpoints follow in later steps. */
@RestController
@RequestMapping("/api/videos")
public class VideoController {

    private static final MediaType VIDEO_MP4 = MediaType.parseMediaType("video/mp4");

    private final VideoService videos;

    public VideoController(VideoService videos) {
        this.videos = videos;
    }

    /** Upload: multipart form with file, and optional title and tags. Answers 201 Created. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> upload(@AuthenticationPrincipal CurrentUser user,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "tags", required = false) String tags) {
        UploadResponse created = videos.upload(user.id(), file, title, tags);
        return ResponseEntity.created(URI.create("/api/videos/" + created.videoId())).body(created);
    }

    /** One video with its processing status. */
    @GetMapping("/{id}")
    public VideoResponse detail(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
        return videos.detail(user, id);
    }

    /**
     * Plays the video. Spring answers "Range: bytes=..." requests with 206 Partial Content and
     * just that part, which is what lets the browser's player jump to any moment.
     */
    @GetMapping("/{id}/stream")
    public ResponseEntity<Resource> stream(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
        Path file = videos.playableFile(user, id);
        return ResponseEntity.ok().contentType(VIDEO_MP4).body(new FileSystemResource(file));
    }

    /** Rename and/or re-tag: {"title": "...", "tags": "..."}; a field left out stays as it is. */
    @PatchMapping("/{id}")
    public VideoResponse update(@AuthenticationPrincipal CurrentUser user, @PathVariable long id,
            @RequestBody VideoUpdateRequest request) {
        return videos.update(user, id, request);
    }

    /** Deletes the video, its job, frames, thumbnails and files: 204 No Content. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
        videos.delete(user, id);
        return ResponseEntity.noContent().build();
    }

    /** The user's videos (an ADMIN: everyone's) with their processing status. */
    @GetMapping
    public List<VideoResponse> library(@AuthenticationPrincipal CurrentUser user) {
        return videos.library(user);
    }
}
