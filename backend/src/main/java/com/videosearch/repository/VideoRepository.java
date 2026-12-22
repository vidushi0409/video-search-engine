package com.videosearch.repository;

import com.videosearch.entity.Video;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VideoRepository extends JpaRepository<Video, Long> {

    /** A user's library, newest first. */
    List<Video> findByOwnerIdOrderByUploadedAtDescIdDesc(Long ownerId);

    /** Every video, newest first (ADMIN only). */
    List<Video> findAllByOrderByUploadedAtDescIdDesc();

    /** Empty when the video does not exist or belongs to someone else: both become 404. */
    Optional<Video> findByIdAndOwnerId(Long id, Long ownerId);

    /**
     * Deletes the video with one SQL DELETE; ON DELETE CASCADE in the database removes its job
     * and frames. A bulk query bypasses Hibernate's memory of loaded objects, so a job loaded
     * earlier in the same transaction cannot stop it (TransientPropertyValueException).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Video v WHERE v.id = :id")
    int deleteDirectly(@Param("id") long id);
}
