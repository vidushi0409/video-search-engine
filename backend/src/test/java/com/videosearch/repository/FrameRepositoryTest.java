package com.videosearch.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.videosearch.DatabaseTest;
import com.videosearch.dto.FrameMatch;
import com.videosearch.dto.FrameSearchFilter;
import com.videosearch.dto.NewFrame;
import com.videosearch.entity.Role;
import com.videosearch.entity.User;
import com.videosearch.entity.Video;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.jdbc.core.JdbcTemplate;

@DatabaseTest
class FrameRepositoryTest {

    private static final int DIM = NewFrame.EMBEDDING_DIMENSIONS;

    @Autowired private FrameRepository frames;
    @Autowired private UserRepository users;
    @Autowired private VideoRepository videos;
    @Autowired private JdbcTemplate jdbc;

    private User asha;
    private User ben;

    @BeforeEach
    void createUsers() {
        asha = users.saveAndFlush(new User("Asha", "asha@example.com", "x", Role.USER));
        ben = users.saveAndFlush(new User("Ben", "ben@example.com", "x", Role.USER));
    }

    private Video video(User owner, String title, String tags) {
        return videos.saveAndFlush(new Video(owner, title, tags));
    }

    /** A vector pointing exactly along one axis: cosine with another axis is 0. */
    private static float[] axis(int index) {
        float[] v = new float[DIM];
        v[index] = 1;
        return v;
    }

    /** Halfway between two axes: cosine 0.707 with each of them. */
    private static float[] between(int a, int b) {
        float[] v = new float[DIM];
        v[a] = (float) Math.sqrt(0.5);
        v[b] = (float) Math.sqrt(0.5);
        return v;
    }

    private static float[] randomUnit(Random random) {
        float[] v = new float[DIM];
        double norm = 0;
        for (int i = 0; i < DIM; i++) {
            v[i] = (float) random.nextGaussian();
            norm += v[i] * v[i];
        }
        for (int i = 0; i < DIM; i++) {
            v[i] /= (float) Math.sqrt(norm);
        }
        return v;
    }

    private static NewFrame frame(double start, float[] embedding) {
        return new NewFrame(start, start + 1, "thumbnails/x/" + (int) start + ".jpg", embedding);
    }

    @Test
    void insertsAWholeChunkAndCountsIt() {
        Video video = video(asha, "Gate", null);
        List<NewFrame> chunk = new ArrayList<>();
        for (int s = 0; s < 8; s++) {
            chunk.add(frame(s * 7, axis(s)));
        }

        assertThat(frames.insertAll(video.getId(), chunk)).isEqualTo(8);
        assertThat(frames.insertAll(video.getId(), List.of())).isZero();
        assertThat(frames.countByVideo(video.getId())).isEqualTo(8);
    }

    @Test
    void deleteRangeIncludesTheStartAndExcludesTheEnd() {
        Video video = video(asha, "Gate", null);
        List<NewFrame> twoChunks = new ArrayList<>();
        for (int s = 0; s <= 60; s += 10) {               // 0, 10, ... 60
            twoChunks.add(frame(s, axis(s)));
        }
        frames.insertAll(video.getId(), twoChunks);

        assertThat(frames.deleteRange(video.getId(), 0, 60)).isEqualTo(6);
        assertThat(frames.countByVideo(video.getId())).isEqualTo(1);   // the frame at 60 s
    }

    @Test
    void redoingAChunkLeavesNoDuplicates() {
        Video video = video(asha, "Gate", null);
        List<NewFrame> chunk = List.of(frame(0, axis(0)), frame(12, axis(1)), frame(30, axis(2)));
        frames.insertAll(video.getId(), chunk);

        frames.deleteRange(video.getId(), 0, 60);       // what ChunkStore will do on a retry
        frames.insertAll(video.getId(), chunk);

        assertThat(frames.countByVideo(video.getId())).isEqualTo(3);
    }

    @Test
    void theSameMomentCannotBeStoredTwice() {
        Video video = video(asha, "Gate", null);
        frames.insertAll(video.getId(), List.of(frame(5, axis(0))));

        assertThatThrownBy(() -> frames.insertAll(video.getId(), List.of(frame(5, axis(1)))))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void searchReturnsTheClosestFramesFirstWithCosineScores() {
        Video video = video(asha, "Gate", null);
        frames.insertAll(video.getId(), List.of(
                frame(0, axis(1)),          // unrelated to the query: cosine 0
                frame(10, between(0, 1)),   // partly similar: cosine 0.707
                frame(20, axis(0))));       // same direction: cosine 1

        List<FrameMatch> found = frames.search(axis(0), FrameSearchFilter.forUser(asha.getId()), 10);

        assertThat(found).extracting(FrameMatch::startSec).containsExactly(20.0, 10.0, 0.0);
        assertThat(found.get(0).score()).isCloseTo(1.0, within(1e-6));
        assertThat(found.get(1).score()).isCloseTo(Math.sqrt(0.5), within(1e-6));
        assertThat(found.get(2).score()).isCloseTo(0.0, within(1e-6));
        assertThat(found.get(0).videoTitle()).isEqualTo("Gate");
        assertThat(found.get(0).thumbnailPath()).isEqualTo("thumbnails/x/20.jpg");
        assertThat(found.get(0).endSec()).isEqualTo(21.0);
    }

    @Test
    void searchNeverReturnsAnotherUsersFrames() {
        frames.insertAll(video(ben, "Ben's", null).getId(), List.of(frame(0, axis(0))));
        Video ashas = video(asha, "Asha's", null);
        frames.insertAll(ashas.getId(), List.of(frame(0, axis(1))));

        List<FrameMatch> found = frames.search(axis(0), FrameSearchFilter.forUser(asha.getId()), 10);

        assertThat(found).extracting(FrameMatch::videoId).containsOnly(ashas.getId());
    }

    @Test
    void searchCanBeLimitedToChosenVideos() {
        Video gate = video(asha, "Gate", null);
        Video garden = video(asha, "Garden", null);
        frames.insertAll(gate.getId(), List.of(frame(0, axis(0))));
        frames.insertAll(garden.getId(), List.of(frame(0, axis(0))));

        FrameSearchFilter onlyGarden =
                new FrameSearchFilter(asha.getId(), List.of(garden.getId()), null, null, null);

        assertThat(frames.search(axis(0), onlyGarden, 10))
                .extracting(FrameMatch::videoId).containsExactly(garden.getId());
    }

    @Test
    void tagFilterIgnoresCaseAndTreatsWildcardsAsText() {
        Video cars = video(asha, "Street", "Cars,Night");
        Video percent = video(asha, "Sale", "50%_off");
        Video other = video(asha, "Garden", "plants");
        for (Video v : List.of(cars, percent, other)) {
            frames.insertAll(v.getId(), List.of(frame(0, axis(0))));
        }

        assertThat(frames.search(axis(0), new FrameSearchFilter(asha.getId(), null, "car", null, null), 10))
                .extracting(FrameMatch::videoId).containsExactly(cars.getId());
        // "%" must not mean "anything": only the video whose tags really contain "%_" matches.
        assertThat(frames.search(axis(0), new FrameSearchFilter(asha.getId(), null, "%_", null, null), 10))
                .extracting(FrameMatch::videoId).containsExactly(percent.getId());
    }

    @Test
    void dateFilterIncludesTheStartAndExcludesTheEnd() {
        Video march1 = video(asha, "March 1", null);
        Video march5 = video(asha, "March 5", null);
        Video march6 = video(asha, "March 6", null);
        setUploadedAt(march1, "2026-03-01T00:00:00Z");
        setUploadedAt(march5, "2026-03-05T23:59:59Z");
        setUploadedAt(march6, "2026-03-06T00:00:00Z");
        for (Video v : List.of(march1, march5, march6)) {
            frames.insertAll(v.getId(), List.of(frame(0, axis(0))));
        }

        FrameSearchFilter firstToFifth = new FrameSearchFilter(asha.getId(), null, null,
                Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-06T00:00:00Z"));

        assertThat(frames.search(axis(0), firstToFifth, 10))
                .extracting(FrameMatch::videoId)
                .containsExactlyInAnyOrder(march1.getId(), march5.getId());
    }

    @Test
    void aUserWithFewFramesAmongManyStillGetsAllOfThem() {
        // 1,000 random frames belong to Ben, only 5 to Asha. The index alone looks at
        // 200 candidates, most of them Ben's; iterative_scan keeps searching until the
        // owner filter has let enough rows through.
        Random random = new Random(42);
        Video bens = video(ben, "Ben's", null);
        List<NewFrame> many = new ArrayList<>();
        for (int s = 0; s < 1000; s++) {
            many.add(frame(s, randomUnit(random)));
        }
        frames.insertAll(bens.getId(), many);
        Video ashas = video(asha, "Asha's", null);
        List<NewFrame> few = new ArrayList<>();
        for (int s = 0; s < 5; s++) {
            few.add(frame(s, randomUnit(random)));
        }
        frames.insertAll(ashas.getId(), few);
        jdbc.execute("ANALYZE frames");
        // At this size the planner may simply read every row (exact, and the test would
        // prove nothing). Force the HNSW index path that big tables and prepared
        // statements get, for this test's transaction only.
        forceIndexPath();

        List<FrameMatch> found =
                frames.search(randomUnit(random), FrameSearchFilter.forUser(asha.getId()), 10);

        // Without iterative_scan this returns 0 rows (measured with psql on 5,000 + 5 frames).
        // HNSW is approximate, so ask for most of them, not for all 5.
        assertThat(found).hasSizeGreaterThanOrEqualTo(4)
                .extracting(FrameMatch::videoId).containsOnly(ashas.getId());
    }

    @Test
    void theSearchUsesTheHnswIndexWhenTheIndexPathIsTaken() {
        // With sorting and the other scan types off, only the HNSW index can return rows in
        // distance order, whatever statistics earlier tests left behind.
        forceIndexPath();
        List<String> plan = jdbc.queryForList("""
                EXPLAIN (COSTS OFF)
                SELECT f.id FROM frames f JOIN videos v ON v.id = f.video_id
                WHERE v.owner_id = 1 ORDER BY f.embedding <=> CAST(? AS vector) LIMIT 10
                """, String.class, new com.pgvector.PGvector(axis(0)).toString());

        assertThat(String.join("\n", plan)).contains("Index Scan using idx_frames_embedding");
    }

    @Test
    void searchRejectsAWrongSizeQueryAndABadLimit() {
        // @Repository makes Spring wrap IllegalArgumentException as
        // InvalidDataAccessApiUsageException ("the repository was called wrongly").
        FrameSearchFilter filter = FrameSearchFilter.forUser(asha.getId());

        assertThatThrownBy(() -> frames.search(new float[512], filter, 10))
                .isInstanceOf(InvalidDataAccessApiUsageException.class).hasMessageContaining("512");
        assertThatThrownBy(() -> frames.search(axis(0), filter, 0))
                .isInstanceOf(InvalidDataAccessApiUsageException.class);
        assertThatThrownBy(() -> frames.search(axis(0), filter, FrameRepository.MAX_RESULTS + 1))
                .isInstanceOf(InvalidDataAccessApiUsageException.class);
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertThat(FrameRepository.escapeLike("50%_off\\")).isEqualTo("50\\%\\_off\\\\");
    }

    /** For this test's transaction only: leave the planner no way but the HNSW index. */
    private void forceIndexPath() {
        jdbc.execute("SET LOCAL enable_seqscan = off");
        jdbc.execute("SET LOCAL enable_bitmapscan = off");
        jdbc.execute("SET LOCAL enable_hashjoin = off");
        jdbc.execute("SET LOCAL enable_sort = off");
    }

    private void setUploadedAt(Video video, String instant) {
        jdbc.update("UPDATE videos SET uploaded_at = ?::timestamptz WHERE id = ?",
                instant, video.getId());
    }
}
