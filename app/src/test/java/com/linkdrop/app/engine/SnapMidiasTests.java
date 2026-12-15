package com.linkdrop.app.engine;

import com.linkdrop.app.util.FormatUtils;
import com.linkdrop.app.util.UrlUtils;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * Unit tests for SnapMidias yt-dlp command builder, MP3 320k/128k flags,
 * video quality selectors, progress parser, and media file discovery.
 */
public final class SnapMidiasTests {

    private static int passed = 0;

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | expected=" + expected + ", actual=" + actual);
        }
        passed++;
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
        passed++;
    }

    private static String findOptionValue(List<YtDlpCommandBuilder.OptionPair> opts, String flag) {
        for (YtDlpCommandBuilder.OptionPair p : opts) {
            if (flag.equals(p.flag)) {
                return p.value;
            }
        }
        return null;
    }

    private static boolean hasFlag(List<YtDlpCommandBuilder.OptionPair> opts, String flag) {
        for (YtDlpCommandBuilder.OptionPair p : opts) {
            if (flag.equals(p.flag)) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] args) throws Exception {
        testAudioMp3HighAndCompact();
        testVideoQualityFormats();
        testProgressFormatting();
        testFileDiscovery();
        testUrlAndFormatUtils();
        System.out.println("ALL SNAPMIDIAS TESTS PASSED (" + passed + " assertions verified)");
    }

    private static void testAudioMp3HighAndCompact() {
        File dir = new File("/tmp/snapmidias_test");

        List<YtDlpCommandBuilder.OptionPair> highOpts =
                YtDlpCommandBuilder.buildOptions(dir, true, YtDlpCommandBuilder.AUDIO_QUALITY_HIGH_320K);
        assertTrue(hasFlag(highOpts, "-x"), "Audio high has -x");
        assertEquals("mp3", findOptionValue(highOpts, "--audio-format"), "Audio high format mp3");
        assertEquals("0", findOptionValue(highOpts, "--audio-quality"), "Audio high quality 0 (320kbps)");
        assertEquals("libaria2c.so", findOptionValue(highOpts, "--downloader"), "Uses aria2c");
        assertTrue(hasFlag(highOpts, "--embed-metadata"), "Embeds metadata");
        assertTrue(hasFlag(highOpts, "--no-playlist"), "Single item mode");

        List<YtDlpCommandBuilder.OptionPair> compactOpts =
                YtDlpCommandBuilder.buildOptions(dir, true, YtDlpCommandBuilder.AUDIO_QUALITY_COMPACT_128K);
        assertTrue(hasFlag(compactOpts, "-x"), "Audio compact has -x");
        assertEquals("mp3", findOptionValue(compactOpts, "--audio-format"), "Audio compact format mp3");
        assertEquals("128K", findOptionValue(compactOpts, "--audio-quality"), "Audio compact quality 128K");
    }

    private static void testVideoQualityFormats() {
        File dir = new File("/tmp/snapmidias_test");
        File cacheDir = new File("/tmp/snapmidias_cache");

        List<YtDlpCommandBuilder.OptionPair> bestOpts =
                YtDlpCommandBuilder.buildOptions(dir, cacheDir, false, 0);
        assertEquals("bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best[ext=mp4]/best",
                findOptionValue(bestOpts, "-f"), "Best video format");
        assertEquals("mp4", findOptionValue(bestOpts, "--merge-output-format"), "Merges to mp4");
        assertEquals("libaria2c.so", findOptionValue(bestOpts, "--downloader"), "Video uses aria2c");
        assertTrue(hasFlag(bestOpts, "--force-ipv4"), "Forces IPv4 to avoid mobile timeout stalls");
        assertEquals(cacheDir.getAbsolutePath(), findOptionValue(bestOpts, "--cache-dir"), "Uses yt-dlp player cache");
        assertTrue(findOptionValue(bestOpts, "--downloader-args").contains("--file-allocation=none"), "aria2c disables pre-allocation freeze");
        assertTrue(findOptionValue(bestOpts, "--downloader-args").contains("--disable-ipv6=true"), "aria2c disables IPv6 stall");

        List<YtDlpCommandBuilder.OptionPair> p1080 =
                YtDlpCommandBuilder.buildOptions(dir, false, 1080);
        assertTrue(findOptionValue(p1080, "-f").contains("height<=1080"), "1080p height cap");

        List<YtDlpCommandBuilder.OptionPair> p720 =
                YtDlpCommandBuilder.buildOptions(dir, false, 720);
        assertTrue(findOptionValue(p720, "-f").contains("height<=720"), "720p height cap");

        List<YtDlpCommandBuilder.OptionPair> p480 =
                YtDlpCommandBuilder.buildOptions(dir, false, 480);
        assertTrue(findOptionValue(p480, "-f").contains("height<=480"), "480p height cap");
    }

    private static void testProgressFormatting() {
        assertEquals("Convertendo para MP3 (320 kbps)…",
                YtDlpCommandBuilder.formatProgressLine("[ExtractAudio] Destination: song.mp3", 100f, 0L, true, 0),
                "MP3 320k post-processing message");
        assertEquals("Convertendo para MP3 (128 kbps)…",
                YtDlpCommandBuilder.formatProgressLine("[ExtractAudio] Destination: song.mp3", 100f, 0L, true, 1),
                "MP3 128k post-processing message");
        assertEquals("Combinando vídeo e áudio (FFmpeg)…",
                YtDlpCommandBuilder.formatProgressLine("[Merger] Merging formats into \"clip.mp4\"", 100f, 0L, false, 1080),
                "FFmpeg merge message");
        assertEquals("Baixando • 42% • restante 01:05",
                YtDlpCommandBuilder.formatProgressLine("[download] 42.0% of 10MiB", 42.0f, 65L, false, 0),
                "Download percent and ETA");
    }

    private static void testFileDiscovery() throws Exception {
        File tmpDir = Files.createTempDirectory("snapmidias_disc_").toFile();
        try {
            File part = new File(tmpDir, "video.mp4.part");
            File aria = new File(tmpDir, "video.mp4.aria2");
            File thumb = new File(tmpDir, "video.webp");
            File mp3 = new File(tmpDir, "Minha Musica.mp3");
            Files.write(part.toPath(), "partial".getBytes(StandardCharsets.UTF_8));
            Files.write(aria.toPath(), "meta".getBytes(StandardCharsets.UTF_8));
            Files.write(thumb.toPath(), "img".getBytes(StandardCharsets.UTF_8));
            Files.write(mp3.toPath(), "ID3_MP3_BYTES".getBytes(StandardCharsets.UTF_8));

            File found = YtDlpCommandBuilder.findDownloadedMediaFile(tmpDir, true);
            assertEquals("Minha Musica.mp3", found.getName(), "Finds final MP3 ignoring temp artifacts");
            assertEquals("Minha Musica", YtDlpCommandBuilder.extractBaseTitle(found, "fallback"), "Extracts base title");
            assertEquals("mp3", YtDlpCommandBuilder.extractExtension(found, true), "Extracts extension");
        } finally {
            File[] files = tmpDir.listFiles();
            if (files != null) {
                for (File f : files) f.delete();
            }
            tmpDir.delete();
        }
    }

    private static void testUrlAndFormatUtils() {
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=123",
                UrlUtils.extractFirstUrl("Olha isso https://youtu.be/dQw4w9WgXcQ?si=123."),
                "Extract URL from share sheet text");
        assertEquals("YouTube", UrlUtils.detectPlatform("https://youtu.be/dQw4w9WgXcQ"), "Detect YT");
        assertEquals("Instagram", UrlUtils.detectPlatform("https://www.instagram.com/reel/AbCd/"), "Detect IG");
        assertEquals("audio/mpeg", FormatUtils.mimeTypeForExtension("mp3"), "MP3 MIME type");
        assertEquals("video/mp4", FormatUtils.mimeTypeForExtension("mp4"), "MP4 MIME type");
    }
}
