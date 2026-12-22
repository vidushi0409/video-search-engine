package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.videosearch.config.AppProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The storage folder is the only place Java reads and deletes files, so its path check is a
 * security boundary: a path from the database or a request must never reach outside it.
 */
class StorageServiceTest {

    @TempDir Path temp;
    private Path root;
    private StorageService storage;

    @BeforeEach
    void setUp() throws IOException {
        root = temp.resolve("storage");
        storage = new StorageService(new AppProperties(root.toString(), "http://127.0.0.1:8000", "m", 60,
                1L << 30, new AppProperties.Search(0, 0, 0.03, 3, 30), new AppProperties.Jwt("", 120, false)));
        Files.writeString(temp.resolve("outside.txt"), "must survive");
    }

    @Test
    void createsTheFolderAndResolvesPathsInsideIt() {
        assertThat(root).isDirectory();
        assertThat(storage.resolve("videos/12/original.mov")).isEqualTo(root.resolve("videos/12/original.mov").toAbsolutePath());
        assertThat(storage.resolve("videos/12/../13/a.mp4")).isEqualTo(root.resolve("videos/13/a.mp4").toAbsolutePath());
    }

    @ParameterizedTest
    @ValueSource(strings = {"../outside.txt", "videos/../../outside.txt", "..", ".", "videos/..",
                            "/etc/passwd", "C:/Windows/win.ini", "C:\\Windows\\win.ini", "\\\\server\\share\\x"})
    void refusesPathsOutsideTheFolderOrTheFolderItself(String path) {
        assertThatThrownBy(() -> storage.resolve(path))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outside the storage folder");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void refusesAnEmptyPath(String path) {
        assertThatThrownBy(() -> storage.resolve(path)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Empty storage path");
        assertThatThrownBy(() -> storage.resolve(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deletesAFolderWithEverythingInIt() throws IOException {
        Files.createDirectories(root.resolve("thumbnails/7/sub"));
        Files.write(root.resolve("thumbnails/7/000001.jpg"), new byte[] {1});
        Files.write(root.resolve("thumbnails/7/sub/x.jpg"), new byte[] {2});
        Files.createDirectories(root.resolve("thumbnails/8"));

        storage.deleteFolder("thumbnails/7");

        assertThat(root.resolve("thumbnails/7")).doesNotExist();
        assertThat(root.resolve("thumbnails/8")).isDirectory();          // its neighbour stays
    }

    @Test
    void aMissingFolderIsFine() {
        storage.deleteFolder("videos/999");

        assertThat(root.resolve("videos/999")).doesNotExist();
    }

    @Test
    void deleteNeverReachesOutside() {
        assertThatThrownBy(() -> storage.deleteFolder("..")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.deleteFolder(".")).isInstanceOf(IllegalArgumentException.class);

        assertThat(temp.resolve("outside.txt")).hasContent("must survive");
        assertThat(root).isDirectory();
    }
}
