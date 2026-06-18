package com.vkrs.catalog;

import java.nio.file.Path;
import java.util.Locale;

final class AudioMimeTypes {

    private AudioMimeTypes() {
    }

    static String mimeType(Path path) {
        return switch (extension(path)) {
            case "aac" -> "audio/aac";
            case "aif", "aifc", "aiff" -> "audio/aiff";
            case "alac" -> "audio/alac";
            case "ape" -> "audio/x-ape";
            case "flac" -> "audio/flac";
            case "m4a", "mp4" -> "audio/mp4";
            case "mka" -> "audio/x-matroska";
            case "mp3" -> "audio/mpeg";
            case "oga", "ogg" -> "audio/ogg";
            case "opus" -> "audio/opus";
            case "wav", "wave" -> "audio/wav";
            case "webm" -> "audio/webm";
            case "wma" -> "audio/x-ms-wma";
            default -> "application/octet-stream";
        };
    }

    static String extension(Path path) {
        String fileName = path.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
