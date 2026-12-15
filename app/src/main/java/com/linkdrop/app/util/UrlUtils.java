package com.linkdrop.app.util;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java URL extraction, normalization, and platform detection utilities.
 */
public final class UrlUtils {

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern YT_ID_PATTERN = Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|shorts/|embed/|live/|v/)|youtu\\.be/)([A-Za-z0-9_-]{11})",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern IG_SHORTCODE_PATTERN = Pattern.compile(
            "instagram\\.com/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern VIMEO_ID_PATTERN = Pattern.compile(
            "vimeo\\.com/(?:video/|channels/[^/]+/|groups/[^/]+/videos/)?(\\d+)",
            Pattern.CASE_INSENSITIVE
    );

    private static final String[] DIRECT_MEDIA_EXTS = {
            ".mp4", ".m4v", ".mov", ".webm", ".mkv",
            ".m4a", ".mp3", ".aac", ".ogg", ".opus", ".wav", ".flac"
    };

    private UrlUtils() {}

    /**
     * Extracts the first http/https URL from raw user text (including Share sheet text).
     */
    public static String extractFirstUrl(String input) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        Matcher matcher = URL_PATTERN.matcher(trimmed);
        if (!matcher.find()) {
            return null;
        }
        String url = matcher.group(1);
        // Trim trailing sentence punctuation often appended by share sheets
        while (url.length() > 8 && isTrailingPunctuation(url.charAt(url.length() - 1))) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private static boolean isTrailingPunctuation(char c) {
        return c == '.' || c == ',' || c == ')' || c == ']' || c == '"' || c == '\'' || c == ';';
    }

    public static boolean isValidHttpUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null
                    && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && host != null
                    && !host.isEmpty();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static String detectPlatform(String rawInput) {
        String url = extractFirstUrl(rawInput);
        if (url == null) {
            return null;
        }
        String lower = url.toLowerCase(Locale.US);
        if (extractYouTubeVideoId(url) != null
                || lower.contains("youtube.com")
                || lower.contains("youtu.be")) {
            return "YouTube";
        }
        if (lower.contains("instagram.com") || lower.contains("instagr.am")) {
            return "Instagram";
        }
        if (lower.contains("reddit.com") || lower.contains("redd.it")) {
            return "Reddit";
        }
        if (lower.contains("vimeo.com")) {
            return "Vimeo";
        }
        if (lower.contains("tiktok.com")) {
            return "TikTok";
        }
        if (lower.contains("twitter.com") || lower.contains("x.com")) {
            return "X / Twitter";
        }
        if (hasDirectMediaExtension(url)) {
            return "Link direto";
        }
        return "Web";
    }

    public static String extractYouTubeVideoId(String url) {
        if (url == null) {
            return null;
        }
        Matcher m = YT_ID_PATTERN.matcher(url);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    public static String extractInstagramShortcode(String url) {
        if (url == null) {
            return null;
        }
        Matcher m = IG_SHORTCODE_PATTERN.matcher(url);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    public static boolean isInstagramUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("instagram.com") || lower.contains("instagr.am");
    }

    public static boolean isRedditUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("reddit.com") || lower.contains("redd.it");
    }

    public static String extractVimeoId(String url) {
        if (url == null) {
            return null;
        }
        Matcher m = VIMEO_ID_PATTERN.matcher(url);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    public static boolean hasDirectMediaExtension(String url) {
        if (url == null) {
            return false;
        }
        String path = url.toLowerCase(Locale.US);
        int queryIdx = path.indexOf('?');
        if (queryIdx >= 0) {
            path = path.substring(0, queryIdx);
        }
        int hashIdx = path.indexOf('#');
        if (hashIdx >= 0) {
            path = path.substring(0, hashIdx);
        }
        for (String ext : DIRECT_MEDIA_EXTS) {
            if (path.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static String guessExtensionFromUrl(String url, boolean audioOnly) {
        if (url != null) {
            String path = url.toLowerCase(Locale.US);
            int q = path.indexOf('?');
            if (q >= 0) {
                path = path.substring(0, q);
            }
            for (String ext : DIRECT_MEDIA_EXTS) {
                if (path.endsWith(ext)) {
                    return ext.substring(1);
                }
            }
        }
        return audioOnly ? "m4a" : "mp4";
    }

    public static String sanitizeFilename(String rawName, String fallback) {
        String base = (rawName == null || rawName.trim().isEmpty()) ? fallback : rawName.trim();
        // Replace forbidden filesystem characters
        String clean = base.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (clean.isEmpty()) {
            clean = fallback;
        }
        if (clean.length() > 80) {
            clean = clean.substring(0, 80).trim();
        }
        // Avoid trailing dots
        while (clean.endsWith(".")) {
            clean = clean.substring(0, clean.length() - 1).trim();
        }
        return clean.isEmpty() ? fallback : clean;
    }
}
