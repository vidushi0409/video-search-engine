package com.videosearch.service;

import com.videosearch.exception.BadRequestException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Checks and clean-ups for uploads. Pure functions, so they are easy to test. */
public final class VideoFiles {

    /** FR-3: the video types that can be uploaded. */
    public static final Set<String> EXTENSIONS = Set.of("mp4", "mov", "avi", "mkv");

    /** How many bytes of the file's start are needed to recognise its type. */
    public static final int HEADER_BYTES = 12;

    /** MP4 and MOV start with a "box": 4 bytes of size, then one of these names. */
    private static final Set<String> MP4_BOXES = Set.of("ftyp", "moov", "mdat", "free", "skip", "wide", "pnot");

    private VideoFiles() {
    }

    /** "Holiday.MOV" gives "mov". Unsupported or missing extensions give a 400 error. */
    public static String extensionOf(String filename) {
        String name = filename == null ? "" : filename.strip();
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(ext)) {
            throw new BadRequestException("Only MP4, MOV, AVI and MKV videos can be uploaded.");
        }
        return ext;
    }

    /**
     * Whether the first bytes match the extension, so a renamed text or image file is refused
     * before it is stored. FFmpeg still makes the final check when the video is prepared.
     */
    public static boolean looksLike(String ext, byte[] head) {
        if (head == null || head.length < HEADER_BYTES) {
            return false;
        }
        return switch (ext) {
            case "mp4", "mov" -> MP4_BOXES.contains(ascii(head, 4, 4));
            case "avi" -> ascii(head, 0, 4).equals("RIFF") && ascii(head, 8, 4).equals("AVI ");
            case "mkv" -> (head[0] & 0xFF) == 0x1A && (head[1] & 0xFF) == 0x45
                    && (head[2] & 0xFF) == 0xDF && (head[3] & 0xFF) == 0xA3;
            default -> false;
        };
    }

    private static String ascii(byte[] bytes, int from, int length) {
        return new String(Arrays.copyOfRange(bytes, from, from + length), StandardCharsets.ISO_8859_1);
    }

    /** The title, or the file name without its extension; no control characters, at most 255. */
    public static String cleanTitle(String title, String filename) {
        String text = title == null ? "" : stripControl(title).strip();
        if (text.isEmpty()) {
            String name = filename == null ? "" : stripControl(filename).strip();
            name = name.replaceAll("^.*[/\\\\]", "");             // browsers may send a full path
            int dot = name.lastIndexOf('.');
            text = (dot >= 0 ? name.substring(0, dot) : name).strip();    // ".mp4" gives ""
        }
        if (text.isEmpty()) {
            text = "Untitled video";
        }
        return text.length() > 255 ? text.substring(0, 255) : text;
    }

    /** " car , Gate,, night " gives "car,Gate,night"; nothing gives null. At most 255 characters. */
    public static String cleanTags(String tags) {
        if (tags == null) {
            return null;
        }
        String joined = Arrays.stream(stripControl(tags).split(","))
                .map(String::strip).filter(t -> !t.isEmpty()).distinct()
                .collect(Collectors.joining(","));
        if (joined.isEmpty()) {
            return null;
        }
        if (joined.length() > 255) {
            throw new BadRequestException("Tags can be at most 255 characters in total.");
        }
        return joined;
    }

    private static String stripControl(String text) {
        return text.replaceAll("\\p{Cntrl}", " ");
    }
}
