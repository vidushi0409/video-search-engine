package com.videosearch.service;

import com.videosearch.config.AppProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import org.springframework.stereotype.Service;

/**
 * The storage/ folder shared with the AI service. Paths in the database are relative to it
 * ("videos/12/original.mov"), so both programs can find the same file.
 */
@Service
public class StorageService {

    private final Path root;

    public StorageService(AppProperties props) {
        this.root = Path.of(props.storageDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create the storage folder " + root, e);
        }
    }

    public Path root() {
        return root;
    }

    /** The real location of a storage-relative path. Refuses anything outside storage/. */
    public Path resolve(String relative) {
        if (relative == null || relative.isBlank()) {
            throw new IllegalArgumentException("Empty storage path");
        }
        Path given = Path.of(relative);
        Path resolved = root.resolve(given).normalize();
        if (given.isAbsolute() || given.getRoot() != null || !resolved.startsWith(root)
                || resolved.equals(root)) {
            throw new IllegalArgumentException("Path is outside the storage folder: " + relative);
        }
        return resolved;
    }

    /** Deletes a folder inside storage/ with everything in it. Missing folders are fine. */
    public void deleteFolder(String relative) {
        Path folder = resolve(relative);
        if (!Files.exists(folder)) {
            return;
        }
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete " + folder, e);
        }
    }
}
