package com.videosearch.service;

import com.videosearch.dto.FrameMatch;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns matching frames into the best K clips (DESIGN.md 10.4), a direct port of the
 * reference code there. Pure logic, no database, so it is easy to test.
 *
 * <p>Simply joining all neighbouring matches does not work: in a short video almost every
 * frame is among the 200 results, so everything would join into one long clip. Instead, each
 * clip starts at the best unused frame and only grows over frames that are close in time
 * (gap) and almost as good (margin), up to a maximum length.
 */
public final class ClipBuilder {

    /** One clip. Its score and thumbnail come from its best frame. */
    public record Clip(FrameMatch best, double startSec, double endSec) {

        public double score() {
            return best.score();
        }
    }

    private ClipBuilder() {
    }

    /**
     * @param hits     matching frames, any order (up to 200)
     * @param k        how many clips to return at most
     * @param margin   a neighbour may score at most this much below the clip's best frame
     * @param gap      a neighbour may be at most this many seconds away
     * @param maxLen   a clip is at most this many seconds long
     * @param minScore frames below this score are ignored ("No good match found" if none is left)
     * @return clips, best first
     */
    public static List<Clip> build(List<FrameMatch> hits, int k, double margin, double gap,
            double maxLen, double minScore) {
        List<FrameMatch> kept = hits.stream().filter(h -> h.score() >= minScore).toList();
        Map<Long, List<FrameMatch>> byVideo = new HashMap<>();
        for (FrameMatch h : kept) {
            byVideo.computeIfAbsent(h.videoId(), id -> new ArrayList<>()).add(h);
        }
        byVideo.values().forEach(row -> row.sort(Comparator.comparingDouble(FrameMatch::startSec)));

        List<FrameMatch> seeds = new ArrayList<>(kept);
        seeds.sort(Comparator.comparingDouble(FrameMatch::score).reversed()
                .thenComparingLong(FrameMatch::videoId).thenComparingDouble(FrameMatch::startSec));

        List<Clip> clips = new ArrayList<>();
        Set<FrameMatch> used = new HashSet<>();
        for (FrameMatch seed : seeds) {
            if (clips.size() == k) {
                break;
            }
            if (nearAFinishedClip(seed, clips, gap)) {
                continue;
            }
            List<FrameMatch> row = byVideo.get(seed.videoId());
            int lo = row.indexOf(seed);
            int hi = lo;
            double start = seed.startSec();
            double end = seed.endSec();
            double best = seed.score();

            while (lo > 0) {
                FrameMatch left = row.get(lo - 1);
                if (left.endSec() < start - gap || !fits(left, left.startSec(), end, used, best, margin, maxLen)) {
                    break;
                }
                lo--;
                start = left.startSec();
            }
            while (hi + 1 < row.size()) {
                FrameMatch right = row.get(hi + 1);
                if (right.startSec() > end + gap || !fits(right, start, right.endSec(), used, best, margin, maxLen)) {
                    break;
                }
                hi++;
                end = right.endSec();
            }
            used.addAll(row.subList(lo, hi + 1));
            clips.add(new Clip(seed, start, end));
        }
        return clips;
    }

    private static boolean nearAFinishedClip(FrameMatch h, List<Clip> clips, double gap) {
        for (Clip c : clips) {
            if (c.best().videoId() == h.videoId() && h.startSec() <= c.endSec() + gap
                    && h.endSec() >= c.startSec() - gap) {
                return true;
            }
        }
        return false;
    }

    private static boolean fits(FrameMatch h, double newStart, double newEnd, Set<FrameMatch> used,
            double best, double margin, double maxLen) {
        return !used.contains(h) && h.score() >= best - margin && newEnd - newStart <= maxLen;
    }
}
