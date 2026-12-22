package com.videosearch.service;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.UploadResponse;
import com.videosearch.dto.VideoResponse;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.Video;
import com.videosearch.exception.BadRequestException;
import com.videosearch.exception.ConflictException;
import com.videosearch.exception.NotFoundException;
import com.videosearch.exception.PayloadTooLargeException;
import com.videosearch.repository.ProcessingJobRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.repository.VideoRepository;
import com.videosearch.security.CurrentUser;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/** Uploads and the video library (DESIGN.md 10.2). */
@Service
public class VideoService {

    private final VideoRepository videos;
    private final ProcessingJobRepository jobs;
    private final UserRepository users;
    private final StorageService storage;
    private final ApplicationEventPublisher events;
    private final AppProperties props;

    public VideoService(VideoRepository videos, ProcessingJobRepository jobs, UserRepository users,
            StorageService storage, ApplicationEventPublisher events, AppProperties props) {
        this.videos = videos;
        this.jobs = jobs;
        this.users = users;
        this.storage = storage;
        this.events = events;
        this.props = props;
    }

    /**
     * Checks the file, stores it as videos/{id}/original.{ext} (never under the user's file
     * name), and creates a QUEUED job. Processing starts after this transaction commits.
     */
    @Transactional
    public UploadResponse upload(long ownerId, MultipartFile file, String title, String tags) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Choose a video file to upload.");
        }
        if (file.getSize() > props.maxUploadBytes()) {
            throw new PayloadTooLargeException("The file is " + megabytes(file.getSize())
                    + " MB; the limit is " + megabytes(props.maxUploadBytes()) + " MB.");
        }
        String ext = VideoFiles.extensionOf(file.getOriginalFilename());
        if (!VideoFiles.looksLike(ext, readHead(file))) {
            throw new BadRequestException("This file does not look like a "
                    + ext.toUpperCase() + " video.");
        }

        Video video = videos.save(new Video(users.getReferenceById(ownerId),
                VideoFiles.cleanTitle(title, file.getOriginalFilename()), VideoFiles.cleanTags(tags)));
        String folder = "videos/" + video.getId();
        deleteFolderIfRolledBack(folder);
        String relative = folder + "/original." + ext;
        Path target = storage.resolve(relative);
        try (InputStream in = file.getInputStream()) {
            Files.createDirectories(target.getParent());
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not save the uploaded file", e);
        }
        video.setOriginalPath(relative);

        ProcessingJob job = jobs.save(new ProcessingJob(video));
        events.publishEvent(new JobQueuedEvent(job.getId()));
        return new UploadResponse(video.getId(), job.getId(), job.getStatus().name());
    }

    /** The owner's videos, newest first, each with its job's status and progress. */
    @Transactional(readOnly = true)
    public List<VideoResponse> library(CurrentUser user) {
        List<Video> list = user.isAdmin()
                ? videos.findAllByOrderByUploadedAtDescIdDesc()
                : videos.findByOwnerIdOrderByUploadedAtDescIdDesc(user.id());
        Map<Long, ProcessingJob> jobByVideo = jobs.findByVideoIdIn(
                list.stream().map(Video::getId).toList()).stream()
                .collect(Collectors.toMap(j -> j.getVideo().getId(), Function.identity()));
        return list.stream().map(v -> VideoResponse.of(v, jobByVideo.get(v.getId()))).toList();
    }

    /** One of the owner's videos with its job, or 404. */
    @Transactional(readOnly = true)
    public VideoResponse detail(CurrentUser user, long videoId) {
        Video video = owned(user, videoId);
        return VideoResponse.of(video, jobs.findByVideoId(videoId).orElse(null));
    }

    /**
     * The browser-playable file of one of the owner's videos. 409 while it is not ready: an
     * iPhone .mov only gets its playable MP4 once the AI service has converted it.
     */
    @Transactional(readOnly = true)
    public Path playableFile(CurrentUser user, long videoId) {
        Video video = owned(user, videoId);
        if (video.getPlayablePath() == null) {
            throw new ConflictException("The video is still being prepared.");
        }
        Path file = storage.resolve(video.getPlayablePath());
        if (!Files.isRegularFile(file)) {
            throw new NotFoundException("The video file is missing.");
        }
        return file;
    }

    /** Another user's video answers 404 like a missing one, so ids cannot be probed. */
    private Video owned(CurrentUser user, long videoId) {
        return (user.isAdmin() ? videos.findById(videoId) : videos.findByIdAndOwnerId(videoId, user.id()))
                .orElseThrow(() -> new NotFoundException("Video " + videoId + " was not found."));
    }

    /** If the upload fails after the file was written, remove the file too. */
    private void deleteFolderIfRolledBack(String folder) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    storage.deleteFolder(folder);
                }
            }
        });
    }

    private static byte[] readHead(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(VideoFiles.HEADER_BYTES);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the uploaded file", e);
        }
    }

    private static long megabytes(long bytes) {
        return Math.round(bytes / (1024.0 * 1024.0));
    }
}
