package com.videosearch.controller;

import com.videosearch.exception.NotFoundException;
import com.videosearch.repository.FrameRepository;
import com.videosearch.security.CurrentUser;
import com.videosearch.service.StorageService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The thumbnail of a result frame, only for the owner of its video. */
@RestController
public class FrameController {

    private final FrameRepository frames;
    private final StorageService storage;

    public FrameController(FrameRepository frames, StorageService storage) {
        this.frames = frames;
        this.storage = storage;
    }

    @GetMapping("/api/frames/{id}/thumbnail")
    public ResponseEntity<Resource> thumbnail(@AuthenticationPrincipal CurrentUser user, @PathVariable long id) {
        String relative = frames.findThumbnailPath(id, user.ownerScope())
                .orElseThrow(() -> new NotFoundException("Frame " + id + " was not found."));
        Path file = storage.resolve(relative);
        if (!Files.isRegularFile(file)) {
            throw new NotFoundException("The thumbnail file is missing.");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())  // never in shared caches
                .body(new FileSystemResource(file));
    }
}
