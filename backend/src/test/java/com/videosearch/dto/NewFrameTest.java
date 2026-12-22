package com.videosearch.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Plain unit tests: no database, no Spring. */
class NewFrameTest {

    private static float[] good() {
        float[] v = new float[NewFrame.EMBEDDING_DIMENSIONS];
        v[0] = 1;
        return v;
    }

    @Test
    void acceptsAValidFrame() {
        NewFrame frame = new NewFrame(12, 13, "thumbnails/7/000012.jpg", good());
        assertThat(frame.embedding()).hasSize(768);
    }

    @Test
    void rejectsAnEmbeddingFromADifferentSizedModel() {
        assertThatThrownBy(() -> new NewFrame(0, 1, "t.jpg", new float[512]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("512").hasMessageContaining("768");
    }

    @Test
    void rejectsNaN() {
        float[] v = good();
        v[3] = Float.NaN;
        assertThatThrownBy(() -> new NewFrame(0, 1, "t.jpg", v))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBadTimesAndAMissingThumbnail() {
        assertThatThrownBy(() -> new NewFrame(-1, 1, "t.jpg", good()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NewFrame(5, 5, "t.jpg", good()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NewFrame(Double.NaN, 1, "t.jpg", good()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NewFrame(0, 1, " ", good()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cannotBeChangedFromOutside() {
        float[] v = good();
        NewFrame frame = new NewFrame(0, 1, "t.jpg", v);
        v[0] = 99;
        frame.embedding()[1] = 99;
        assertThat(frame.embedding()[0]).isEqualTo(1);
        assertThat(frame.embedding()[1]).isZero();
    }
}
