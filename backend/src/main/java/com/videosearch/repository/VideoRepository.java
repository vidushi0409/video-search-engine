package com.videosearch.repository;

import com.videosearch.entity.Video;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VideoRepository extends JpaRepository<Video, Long> {

    /** A user's library, newest first. */
    List<Video> findByOwnerIdOrderByUploadedAtDescIdDesc(Long ownerId);

    /** Every video, newest first (ADMIN only). */
    List<Video> findAllByOrderByUploadedAtDescIdDesc();

    /** Empty when the video does not exist or belongs to someone else: both become 404. */
    Optional<Video> findByIdAndOwnerId(Long id, Long ownerId);
}
