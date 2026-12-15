package com.linkdrop.app.engine;

import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure command builder and output parser for yt-dlp + FFmpeg.
 *
 * Tuned for reliable, fast downloads on mobile networks:
 * - Uses yt-dlp's built-in HTTP/DASH/HLS downloader with 10MB chunking and concurrent fragments
 *   (avoids aria2c subprocess overhead and YouTube/Instagram 403/stall issues).
 * - Video quality is capped at 1080p max (default 1080p) with H.264/MP4 priority for fast merge
 *   and universal Android playback compatibility.
 * - Audio extracts true MP3 via bundled FFmpeg (320kbps on Alta, 128K on Compacta).
 */
public final class YtDlpCommandBuilder {

    public static final int DEFAULT_MAX_VIDEO_HEIGHT = 1080;
    public static final int AUDIO_QUALITY_HIGH_320K = 0;
    public static final int AUDIO_QUALITY_COMPACT_128K = 1;

    public static final class OptionPair {
        public final String flag;
        public final String value; // null for standalone flags such as -x or --no-mtime

        public OptionPair(String flag, String value) {
            this.flag = flag;
            this.value = value;
        }
    }

    private YtDlpCommandBuilder() {}

    public static List<OptionPair> buildOptions(File outputDir, boolean audioOnly, int maxQuality) {
        return buildOptions(outputDir, null, audioOnly, maxQuality);
    }

    public static List<OptionPair> buildOptions(File outputDir, File cacheDir,
                                                boolean audioOnly, int maxQuality) {
        List<OptionPair> opts = new ArrayList<OptionPair>();
        opts.add(new OptionPair("--no-mtime", null));
        opts.add(new OptionPair("--no-playlist", null));
        opts.add(new OptionPair("--no-warnings", null));

        // Fast, reliable native yt-dlp downloader tuning (no external aria2c subprocess stalls)
        opts.add(new OptionPair("--socket-timeout", "15"));
        opts.add(new OptionPair("--retries", "3"));
        opts.add(new OptionPair("--fragment-retries", "3"));
        opts.add(new OptionPair("--concurrent-fragments", "4"));
        opts.add(new OptionPair("--http-chunk-size", "10M"));
        if (cacheDir != null) {
            opts.add(new OptionPair("--cache-dir", cacheDir.getAbsolutePath()));
        }

        opts.add(new OptionPair("-o", outputDir.getAbsolutePath() + "/%(title).80s.%(ext)s"));

        if (audioOnly) {
            // True MP3 extraction via bundled FFmpeg: 320kbps (-q 0) for Alta, 128K for Compacta
            opts.add(new OptionPair("-x", null));
            opts.add(new OptionPair("--audio-format", "mp3"));
            opts.add(new OptionPair("--audio-quality",
                    maxQuality == AUDIO_QUALITY_COMPACT_128K ? "128K" : "0"));
            opts.add(new OptionPair("--embed-metadata", null));
        } else {
            int effectiveMax = (maxQuality > 0 && maxQuality <= DEFAULT_MAX_VIDEO_HEIGHT)
                    ? maxQuality
                    : DEFAULT_MAX_VIDEO_HEIGHT;
            opts.add(new OptionPair("-f", buildVideoFormatSelector(effectiveMax)));
            opts.add(new OptionPair("--merge-output-format", "mp4"));
        }

        return opts;
    }

    public static String buildVideoFormatSelector(int maxQuality) {
        int cap = (maxQuality > 0 && maxQuality <= DEFAULT_MAX_VIDEO_HEIGHT)
                ? maxQuality
                : DEFAULT_MAX_VIDEO_HEIGHT;
        return "bestvideo[height<=" + cap + "][ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a]"
                + "/bestvideo[height<=" + cap + "][ext=mp4]+bestaudio[ext=m4a]"
                + "/bestvideo[height<=" + cap + "]+bestaudio"
                + "/best[height<=" + cap + "]/best";
    }

    public static YoutubeDLRequest createRequest(String url, File outputDir, File cacheDir,
                                                 boolean audioOnly, int maxQuality) {
        YoutubeDLRequest request = new YoutubeDLRequest(url);
        for (OptionPair pair : buildOptions(outputDir, cacheDir, audioOnly, maxQuality)) {
            if (pair.value == null) {
                request.addOption(pair.flag);
            } else {
                request.addOption(pair.flag, pair.value);
            }
        }
        return request;
    }

    public static String formatProgressLine(String line, float progress, long etaSeconds,
                                            boolean audioOnly, int maxQuality) {
        if (line != null) {
            String trimmed = line.trim();
            if (trimmed.contains("[ExtractAudio]") || (trimmed.contains("Destination:") && trimmed.endsWith(".mp3"))) {
                return maxQuality == AUDIO_QUALITY_COMPACT_128K
                        ? "Convertendo para MP3 (128 kbps)…"
                        : "Convertendo para MP3 (320 kbps)…";
            }
            if (trimmed.contains("[Merger]") || trimmed.contains("[VideoRemuxer]") || trimmed.contains("Merging formats")) {
                return "Combinando vídeo e áudio (FFmpeg)…";
            }
            if (trimmed.contains("[Metadata]")) {
                return "Aplicando metadados…";
            }
        }

        if (progress >= 0f && progress <= 100f) {
            int pct = Math.min(100, Math.max(0, Math.round(progress)));
            if (etaSeconds > 0 && etaSeconds < 86400) {
                return String.format(Locale.US, "Baixando • %d%% • restante %s", pct, formatEta(etaSeconds));
            }
            return String.format(Locale.US, "Baixando • %d%%", pct);
        }

        return "Analisando e baixando…";
    }

    public static String formatEta(long totalSeconds) {
        long mins = totalSeconds / 60L;
        long secs = totalSeconds % 60L;
        if (mins >= 60L) {
            long hrs = mins / 60L;
            mins = mins % 60L;
            return String.format(Locale.US, "%dh %02dm", hrs, mins);
        }
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    public static File findDownloadedMediaFile(File dir, boolean audioOnly) {
        if (dir == null || !dir.isDirectory()) {
            return null;
        }
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            return null;
        }

        String preferredExt = audioOnly ? ".mp3" : ".mp4";
        File preferredMatch = null;
        File fallbackMatch = null;

        for (File f : files) {
            if (!f.isFile() || f.length() <= 0) {
                continue;
            }
            String lower = f.getName().toLowerCase(Locale.US);
            if (lower.endsWith(".part") || lower.endsWith(".ytdl")
                    || lower.endsWith(".tmp") || lower.endsWith(".aria2")
                    || lower.endsWith(".jpg") || lower.endsWith(".webp") || lower.endsWith(".png")) {
                continue;
            }
            if (lower.endsWith(preferredExt)) {
                if (preferredMatch == null || f.lastModified() > preferredMatch.lastModified()) {
                    preferredMatch = f;
                }
            } else if (fallbackMatch == null || f.length() > fallbackMatch.length()) {
                fallbackMatch = f;
            }
        }

        return preferredMatch != null ? preferredMatch : fallbackMatch;
    }

    public static String extractBaseTitle(File mediaFile, String fallback) {
        if (mediaFile == null) {
            return fallback;
        }
        String name = mediaFile.getName();
        int dot = name.lastIndexOf('.');
        String base = (dot > 0) ? name.substring(0, dot).trim() : name.trim();
        return base.isEmpty() ? fallback : base;
    }

    public static String extractExtension(File mediaFile, boolean audioOnly) {
        if (mediaFile != null) {
            String name = mediaFile.getName();
            int dot = name.lastIndexOf('.');
            if (dot > 0 && dot < name.length() - 1) {
                return name.substring(dot + 1).toLowerCase(Locale.US);
            }
        }
        return audioOnly ? "mp3" : "mp4";
    }
}
