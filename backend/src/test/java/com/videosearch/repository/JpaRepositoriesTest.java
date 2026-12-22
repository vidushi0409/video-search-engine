package com.videosearch.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.videosearch.DatabaseTest;
import com.videosearch.dto.NewFrame;
import com.videosearch.entity.JobStatus;
import com.videosearch.entity.ProcessingJob;
import com.videosearch.entity.QueryType;
import com.videosearch.entity.Role;
import com.videosearch.entity.SearchHistory;
import com.videosearch.entity.User;
import com.videosearch.entity.Video;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@DatabaseTest
class JpaRepositoriesTest {

    @Autowired private UserRepository users;
    @Autowired private VideoRepository videos;
    @Autowired private ProcessingJobRepository jobs;
    @Autowired private SearchHistoryRepository history;
    @Autowired private FrameRepository frames;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;

    private User user(String email) {
        return users.saveAndFlush(new User("Test User", email, "{bcrypt}hash", Role.USER));
    }

    @Test
    void savingAUserFillsIdAndCreationTime() {
        User saved = user("asha@example.com");

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(users.findByEmail("asha@example.com")).get()
                .extracting(User::getRole).isEqualTo(Role.USER);
        assertThat(users.existsByEmail("nobody@example.com")).isFalse();
    }

    @Test
    void twoUsersCannotShareAnEmail() {
        user("same@example.com");

        assertThatThrownBy(() -> user("same@example.com"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void roleIsStoredByName() {
        User admin = users.saveAndFlush(new User("Admin", "admin@example.com", "x", Role.ADMIN));

        String stored = jdbc.queryForObject(
                "SELECT role FROM users WHERE id = ?", String.class, admin.getId());
        assertThat(stored).isEqualTo("ADMIN");
    }

    @Test
    void aUserSeesOnlyTheirOwnVideosNewestFirst() {
        User asha = user("asha@example.com");
        User ben = user("ben@example.com");
        Video first = videos.saveAndFlush(new Video(asha, "Gate camera", "car,gate"));
        Video second = videos.saveAndFlush(new Video(asha, "Garden", null));
        Video bens = videos.saveAndFlush(new Video(ben, "Ben's video", null));

        assertThat(videos.findByOwnerIdOrderByUploadedAtDescIdDesc(asha.getId()))
                .extracting(Video::getTitle).containsExactly("Garden", "Gate camera");
        assertThat(videos.findByIdAndOwnerId(first.getId(), asha.getId())).isPresent();
        assertThat(videos.findByIdAndOwnerId(bens.getId(), asha.getId())).isEmpty();
        assertThat(videos.findAllByOrderByUploadedAtDescIdDesc())
                .extracting(Video::getId).containsSubsequence(bens.getId(), second.getId());
    }

    @Test
    void aNewJobIsQueuedWithZeroProgress() {
        Video video = videos.saveAndFlush(new Video(user("asha@example.com"), "Clip", null));
        ProcessingJob job = jobs.saveAndFlush(new ProcessingJob(video));

        assertThat(job.getStatus()).isEqualTo(JobStatus.QUEUED);
        assertThat(job.getChunksDone()).isZero();
        assertThat(job.progressPercent()).isZero();

        job.setChunksTotal(3);
        job.setChunksDone(1);
        assertThat(job.progressPercent()).isEqualTo(33);
        job.setChunksDone(3);
        assertThat(job.progressPercent()).isEqualTo(100);
    }

    @Test
    void unfinishedJobsAreFoundForRecovery() {
        User asha = user("asha@example.com");
        ProcessingJob queued = jobs.save(new ProcessingJob(videos.save(new Video(asha, "a", null))));
        ProcessingJob running = jobs.save(new ProcessingJob(videos.save(new Video(asha, "b", null))));
        running.setStatus(JobStatus.PROCESSING);
        ProcessingJob done = jobs.save(new ProcessingJob(videos.save(new Video(asha, "c", null))));
        done.setStatus(JobStatus.COMPLETED);
        jobs.flush();

        assertThat(jobs.findByStatusInOrderByIdAsc(List.of(JobStatus.QUEUED, JobStatus.PROCESSING)))
                .extracting(ProcessingJob::getId)
                .containsExactly(queued.getId(), running.getId());
        assertThat(jobs.findByVideoId(done.getVideo().getId())).get()
                .extracting(ProcessingJob::getStatus).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void aVideoHasAtMostOneJob() {
        Video video = videos.saveAndFlush(new Video(user("asha@example.com"), "Clip", null));
        jobs.saveAndFlush(new ProcessingJob(video));

        assertThatThrownBy(() -> jobs.saveAndFlush(new ProcessingJob(video)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deletingAVideoAlsoDeletesItsJobAndFrames() {
        Video video = videos.saveAndFlush(new Video(user("asha@example.com"), "Clip", null));
        jobs.saveAndFlush(new ProcessingJob(video));
        float[] embedding = new float[NewFrame.EMBEDDING_DIMENSIONS];
        embedding[0] = 1;
        frames.insertAll(video.getId(), List.of(new NewFrame(0, 1, "t/0.jpg", embedding)));

        // Like a fresh request: nothing is loaded in Hibernate's memory, so the database's
        // ON DELETE CASCADE removes the job and the frames.
        entityManager.flush();
        entityManager.clear();
        videos.deleteById(video.getId());
        videos.flush();

        assertThat(jobs.findByVideoId(video.getId())).isEmpty();
        assertThat(frames.countByVideo(video.getId())).isZero();
    }

    @Test
    void searchHistoryKeepsTheLatestTwentyNewestFirst() {
        User asha = user("asha@example.com");
        for (int i = 1; i <= 22; i++) {
            history.save(new SearchHistory(asha, QueryType.TEXT, "query " + i, i, 100 + i));
        }
        history.save(new SearchHistory(asha, QueryType.IMAGE, null, 4, 300));
        history.flush();

        List<SearchHistory> latest = history.findTop20ByUserIdOrderBySearchedAtDescIdDesc(asha.getId());
        assertThat(latest).hasSize(20);
        assertThat(latest.get(0).getQueryType()).isEqualTo(QueryType.IMAGE);
        assertThat(latest.get(0).getQueryText()).isNull();
        assertThat(latest.get(1).getQueryText()).isEqualTo("query 22");
    }
}
