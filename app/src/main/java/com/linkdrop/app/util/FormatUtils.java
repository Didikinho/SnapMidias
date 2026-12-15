package com.linkdrop.app.util;

import java.util.Locale;

/**
 * Formatting helpers for byte sizes, download speeds, and MIME types.
 */
public final class FormatUtils {

    private FormatUtils() {}

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "—";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.US, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.US, "%.1f MB", mb);
        }
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }

    public static String formatSpeed(long bytesPerSec) {
        if (bytesPerSec <= 0) {
            return "";
        }
        return formatBytes(bytesPerSec) + "/s";
    }

    public static String mimeTypeForExtension(String ext) {
        if (ext == null) {
            return "video/mp4";
        }
        switch (ext.toLowerCase(Locale.US)) {
            case "mp4":
            case "m4v":
                return "video/mp4";
            case "webm":
                return "video/webm";
            case "mkv":
                return "video/x-matroska";
            case "mov":
                return "video/quicktime";
            case "m4a":
                return "audio/mp4";
            case "mp3":
                return "audio/mpeg";
            case "ogg":
            case "opus":
                return "audio/ogg";
            case "wav":
                return "audio/wav";
            case "aac":
                return "audio/aac";
            case "flac":
                return "audio/flac";
            default:
                return "application/octet-stream";
        }
    }

    public static String unescapeJsonUrl(String raw) {
        if (raw == null) {
            return null;
        }
        return raw
                .replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("\\u003D", "=")
                .replace("\\u002F", "/")
                .replace("\\u002f", "/")
                .replace("\\/", "/")
                .replace("&amp;", "&");
    }
}
