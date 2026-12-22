package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The photo's file name kept in the search history. */
class PhotoNameTest {

    @Test
    void photoNamesAreShortenedToTheFileName() {
        assertThat(SearchService.photoName("/home/me/cat.png")).isEqualTo("cat.png");
        assertThat(SearchService.photoName("C:\\Users\\me\\dog.jpg")).isEqualTo("dog.jpg");
        assertThat(SearchService.photoName("bad\nname.jpg")).isEqualTo("badname.jpg");
        assertThat(SearchService.photoName("   ")).isNull();
        assertThat(SearchService.photoName(null)).isNull();
        assertThat(SearchService.photoName("x".repeat(300))).hasSize(200);
    }
}
