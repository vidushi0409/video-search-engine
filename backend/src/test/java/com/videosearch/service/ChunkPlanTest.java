package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ChunkPlanTest {

    @Test
    void theSampleVideoGivesThreeChunks() {
        ChunkPlan plan = new ChunkPlan(150, 60);

        assertThat(plan.count()).isEqualTo(3);
        assertThat(plan.start(0)).isEqualTo(0);
        assertThat(plan.end(0)).isEqualTo(60);
        assertThat(plan.start(2)).isEqualTo(120);
        assertThat(plan.end(2)).isEqualTo(150);
    }

    @Test
    void anExactMultipleHasNoEmptyLastChunk() {
        assertThat(new ChunkPlan(120, 60).count()).isEqualTo(2);
    }

    @Test
    void aTinyLeftoverJoinsThePreviousChunk() {
        ChunkPlan plan = new ChunkPlan(120.4, 60);

        assertThat(plan.count()).isEqualTo(2);
        assertThat(plan.end(1)).isEqualTo(120.4);
    }

    @Test
    void aLeftoverOfMoreThanOneSecondIsItsOwnChunk() {
        assertThat(new ChunkPlan(121.5, 60).count()).isEqualTo(3);
    }

    @Test
    void aShortVideoIsOneChunk() {
        ChunkPlan plan = new ChunkPlan(0.5, 60);

        assertThat(plan.count()).isEqualTo(1);
        assertThat(plan.end(0)).isEqualTo(0.5);
    }

    @Test
    void noChunkIsLongerThanTheAiServiceAccepts() {
        ChunkPlan plan = new ChunkPlan(3605.9, 119);
        for (int i = 0; i < plan.count(); i++) {
            assertThat(plan.end(i) - plan.start(i)).isLessThanOrEqualTo(120);
        }
    }

    @Test
    void aVideoWithoutLengthIsRefused() {
        assertThatThrownBy(() -> new ChunkPlan(0, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChunkPlan(Double.NaN, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChunkPlan(150, 60).start(3)).isInstanceOf(IndexOutOfBoundsException.class);
    }
}
