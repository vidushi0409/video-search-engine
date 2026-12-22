package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.videosearch.dto.FrameMatch;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** ClipBuilder with the design's settings: margin 0.03, gap 3 s, at most 30 s. */
class ClipBuilderTest {

    private static long nextId = 1;

    private static FrameMatch hit(long video, double start, double end, double score) {
        return new FrameMatch(nextId++, video, "Video " + video, start, end,
                "thumbnails/" + video + "/" + (int) start + ".jpg", score);
    }

    private static List<ClipBuilder.Clip> build(List<FrameMatch> hits, int k) {
        return ClipBuilder.build(hits, k, 0.03, 3.0, 30.0, 0.0);
    }

    @Test
    void theDesignExampleFindsBothRealEvents() {
        // A 10-minute video, one frame per second, every frame among the results (as in a
        // short video). Background scores about 0.05; real events at 100-120 s and 400-410 s.
        Random random = new Random(7);
        List<FrameMatch> hits = new ArrayList<>();
        for (int t = 0; t < 600; t++) {
            double score = 0.05 + random.nextDouble() * 0.01;
            if (t >= 100 && t < 120) {
                score = 0.20 + random.nextDouble() * 0.01;
            } else if (t >= 400 && t < 410) {
                score = 0.18 + random.nextDouble() * 0.01;
            }
            hits.add(hit(1, t, t + 1, score));
        }

        List<ClipBuilder.Clip> clips = build(hits, 5);

        assertThat(clips).hasSize(5);
        assertThat(clips.get(0).startSec()).isEqualTo(100);
        assertThat(clips.get(0).endSec()).isEqualTo(120);
        assertThat(clips.get(1).startSec()).isEqualTo(400);
        assertThat(clips.get(1).endSec()).isEqualTo(410);
        assertThat(clips).allSatisfy(c -> assertThat(c.endSec() - c.startSec()).isLessThanOrEqualTo(30));
        assertThat(clips.get(0).score()).isGreaterThan(clips.get(1).score());
    }

    /** Same fixed scores as the check that ran the design's Python reference code unchanged. */
    private static double referenceScore(int video, int t) {
        if (video == 1) {
            if (t >= 50 && t < 65) {
                return 0.20 + ((t * 13) % 7) / 1000.0;
            }
            if (t >= 200 && t < 241) {
                return 0.15 + ((t * 17) % 9) / 1000.0;
            }
            return 0.05 + ((t * 37) % 11) / 1000.0;
        }
        return t >= 10 && t < 26 ? 0.16 + ((t * 7) % 5) / 1000.0 : 0.04;
    }

    @Test
    void givesExactlyTheClipsOfThePythonReference() {
        List<FrameMatch> hits = new ArrayList<>();
        for (int t = 0; t < 300; t++) {
            hits.add(hit(1, t, t + 1, referenceScore(1, t)));
        }
        for (int t = 0; t < 100; t++) {
            hits.add(hit(2, t, t + 1, referenceScore(2, t)));
        }

        List<ClipBuilder.Clip> clips = build(hits, 6);

        // Output of build_clips() from DESIGN.md 10.4 on the same data (Python 3.11):
        //   video 1 50-65 0.206 | video 2 10-26 0.164 | video 1 200-230 0.158
        //   video 1 230-241 0.158 | video 1 0-30 0.060 | video 1 30-50 0.060
        assertThat(clips).extracting(c -> c.best().videoId() + " " + (int) c.startSec() + "-"
                        + (int) c.endSec() + " " + String.format(java.util.Locale.ROOT, "%.3f", c.score()))
                .containsExactly("1 50-65 0.206", "2 10-26 0.164", "1 200-230 0.158",
                        "1 230-241 0.158", "1 0-30 0.060", "1 30-50 0.060");
    }

    @Test
    void framesBelowTheMinimumGiveNoClips() {
        List<FrameMatch> hits = List.of(hit(1, 0, 1, 0.04), hit(1, 5, 6, 0.06));

        assertThat(ClipBuilder.build(hits, 10, 0.03, 3, 30, 0.10)).isEmpty();
        assertThat(ClipBuilder.build(List.of(), 10, 0.03, 3, 30, 0.0)).isEmpty();
    }

    @Test
    void aClipTakesScoreAndThumbnailFromItsBestFrame() {
        FrameMatch best = hit(1, 11, 12, 0.30);
        List<ClipBuilder.Clip> clips = build(List.of(hit(1, 10, 11, 0.29), best, hit(1, 12, 13, 0.28)), 5);

        assertThat(clips).hasSize(1);
        assertThat(clips.get(0).best()).isEqualTo(best);
        assertThat(clips.get(0).startSec()).isEqualTo(10);
        assertThat(clips.get(0).endSec()).isEqualTo(13);
    }

    @Test
    void aMuchWeakerNeighbourIsNotJoinedNorMadeItsOwnClipRightNextToIt() {
        // 0.25 is more than 0.03 below 0.30, so it is not part of the clip; it is within 3 s of
        // the finished clip, so it does not become a separate clip either.
        List<ClipBuilder.Clip> clips = build(List.of(hit(1, 10, 11, 0.30), hit(1, 11, 12, 0.29),
                hit(1, 12, 13, 0.25)), 5);

        assertThat(clips).hasSize(1);
        assertThat(clips.get(0).endSec()).isEqualTo(12);
    }

    @Test
    void framesFarApartBecomeSeparateClips() {
        List<ClipBuilder.Clip> clips = build(List.of(hit(1, 10, 11, 0.30), hit(1, 20, 21, 0.30)), 5);

        assertThat(clips).hasSize(2);
    }

    @Test
    void aLongEventIsCutAtThirtySeconds() {
        List<FrameMatch> hits = new ArrayList<>();
        for (int t = 0; t < 60; t++) {
            hits.add(hit(1, t, t + 1, 0.30));
        }

        List<ClipBuilder.Clip> clips = build(hits, 5);

        assertThat(clips.get(0).endSec() - clips.get(0).startSec()).isLessThanOrEqualTo(30);
    }

    @Test
    void theSameMomentInTwoVideosGivesTwoClips() {
        List<ClipBuilder.Clip> clips = build(List.of(hit(1, 10, 11, 0.30), hit(2, 10, 11, 0.29)), 5);

        assertThat(clips).extracting(c -> c.best().videoId()).containsExactly(1L, 2L);
    }

    @Test
    void atMostKClipsAreReturnedBestFirst() {
        List<FrameMatch> hits = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            hits.add(hit(1, i * 100, i * 100 + 1, 0.10 + i * 0.01));
        }

        List<ClipBuilder.Clip> clips = build(hits, 3);

        assertThat(clips).hasSize(3);
        assertThat(clips).extracting(ClipBuilder.Clip::startSec).containsExactly(900.0, 800.0, 700.0);
    }

    @Test
    void noFramesGiveNoClips() {
        assertThat(build(List.of(), 10)).isEmpty();
    }

    /**
     * The rules every answer must keep, checked on 500 random searches (seeded, so a failure can
     * be repeated): at most k clips, best first, never overlapping in one video, at most 30 s,
     * each clip containing its best frame, and nothing below the minimum score.
     */
    @Test
    void randomSearchesAlwaysKeepTheRules() {
        Random random = new Random(42);
        for (int run = 0; run < 500; run++) {
            List<FrameMatch> hits = new ArrayList<>();
            int frames = random.nextInt(120);
            for (int i = 0; i < frames; i++) {
                double start = random.nextInt(300);
                hits.add(hit(1 + random.nextInt(3), start, start + 1, random.nextDouble() * 0.3));
            }
            int k = 1 + random.nextInt(15);
            double minScore = random.nextDouble() * 0.2;

            List<ClipBuilder.Clip> clips = ClipBuilder.build(hits, k, 0.03, 3.0, 30.0, minScore);

            String where = "run " + run;
            assertThat(clips).as(where).hasSizeLessThanOrEqualTo(k);
            for (int i = 0; i < clips.size(); i++) {
                ClipBuilder.Clip c = clips.get(i);
                assertThat(c.endSec() - c.startSec()).as(where).isGreaterThan(0).isLessThanOrEqualTo(30.0);
                assertThat(c.best().score()).as(where).isGreaterThanOrEqualTo(minScore);
                assertThat(c.best().startSec()).as(where).isBetween(c.startSec(), c.endSec());
                if (i > 0) {
                    assertThat(c.best().score()).as(where).isLessThanOrEqualTo(clips.get(i - 1).best().score());
                }
                for (int j = 0; j < i; j++) {
                    ClipBuilder.Clip other = clips.get(j);
                    boolean overlap = other.best().videoId() == c.best().videoId()
                            && c.startSec() < other.endSec() && other.startSec() < c.endSec();
                    assertThat(overlap).as(where + ": clips " + j + " and " + i + " overlap").isFalse();
                }
            }
        }
    }
}
