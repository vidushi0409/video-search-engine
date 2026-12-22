package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.videosearch.exception.BadRequestException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class VideoFilesTest {

    static byte[] mp4Header() {
        byte[] b = new byte[16];
        System.arraycopy("ftypisom".getBytes(StandardCharsets.ISO_8859_1), 0, b, 4, 8);
        return b;
    }

    @Test
    void extensionsAreCheckedWithoutCaringAboutCase() {
        assertThat(VideoFiles.extensionOf("Holiday.MOV")).isEqualTo("mov");
        assertThat(VideoFiles.extensionOf("a.b.mkv")).isEqualTo("mkv");
        assertThatThrownBy(() -> VideoFiles.extensionOf("notes.txt")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> VideoFiles.extensionOf("video")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> VideoFiles.extensionOf(null)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void fileStartsAreRecognised() {
        assertThat(VideoFiles.looksLike("mp4", mp4Header())).isTrue();
        assertThat(VideoFiles.looksLike("mov", mp4Header())).isTrue();
        byte[] avi = "RIFF\0\0\0\0AVI LIST".getBytes(StandardCharsets.ISO_8859_1);
        assertThat(VideoFiles.looksLike("avi", avi)).isTrue();
        byte[] mkv = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0, 0, 0, 0, 0, 0, 0, 0};
        assertThat(VideoFiles.looksLike("mkv", mkv)).isTrue();
    }

    @Test
    void aRenamedNonVideoIsRefused() {
        byte[] text = "hello, this is not a video".getBytes(StandardCharsets.UTF_8);
        assertThat(VideoFiles.looksLike("mp4", text)).isFalse();
        assertThat(VideoFiles.looksLike("avi", mp4Header())).isFalse();
        assertThat(VideoFiles.looksLike("mp4", new byte[3])).isFalse();
    }

    @Test
    void titlesFallBackToTheFileName() {
        assertThat(VideoFiles.cleanTitle("  Gate camera ", "x.mp4")).isEqualTo("Gate camera");
        assertThat(VideoFiles.cleanTitle(null, "C:\\Users\\me\\holiday.mp4")).isEqualTo("holiday");
        assertThat(VideoFiles.cleanTitle(" ", ".mp4")).isEqualTo("Untitled video");
        assertThat(VideoFiles.cleanTitle("a\u0000b", "x.mp4")).isEqualTo("a b");
        assertThat(VideoFiles.cleanTitle("x".repeat(300), "x.mp4")).hasSize(255);
    }

    @Test
    void tagsAreTidied() {
        assertThat(VideoFiles.cleanTags(" car , Gate,, night, car ")).isEqualTo("car,Gate,night");
        assertThat(VideoFiles.cleanTags(" , ")).isNull();
        assertThat(VideoFiles.cleanTags(null)).isNull();
        assertThatThrownBy(() -> VideoFiles.cleanTags("t".repeat(256))).isInstanceOf(BadRequestException.class);
    }
}
