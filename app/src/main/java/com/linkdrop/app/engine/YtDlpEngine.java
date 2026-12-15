package com.linkdrop.app.engine;

import android.content.Context;

import com.linkdrop.app.storage.DownloadHistoryStore;
import com.yausername.aria2c.Aria2c;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLException;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/**
 * Wrapper around yausername/youtubedl-android (library + ffmpeg + aria2c) with:
 * - Fast thread-safe initialization (pre-warmed on app open so downloads start instantly)
 * - Automatic yt-dlp updating on first launch / every 72h while in foreground (0% idle battery)
 * - Automatic self-heal update (STABLE -> NIGHTLY fallback) if a download fails due to outdated extractors
 */
public final class YtDlpEngine {

    public static final long AUTO_UPDATE_INTERVAL_MS = 72L * 60L * 60L * 1000L; // 3 days
    public static final long RECOVERY_UPDATE_COOLDOWN_MS = 30L * 60L * 1000L;   // 30 minutes

    public interface ProgressCallback {
        void onProgress(float progress, long etaInSeconds, String line);
    }

    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final Object INIT_LOCK = new Object();
    private static final Object UPDATE_LOCK = new Object();

    private YtDlpEngine() {}

    public static boolean isInitialized() {
        return INITIALIZED.get();
    }

    public static void ensureInitialized(Context context) throws YoutubeDLException {
        if (INITIALIZED.get()) {
            return;
        }
        synchronized (INIT_LOCK) {
            if (INITIALIZED.get()) {
                return;
            }
            Context appContext = context.getApplicationContext();
            YoutubeDL.getInstance().init(appContext);
            FFmpeg.getInstance().init(appContext);
            Aria2c.getInstance().init(appContext);
            INITIALIZED.set(true);
        }
    }

    /**
     * Checks if yt-dlp needs an automatic update (first run or older than minIntervalMs).
     * Runs synchronously on the caller's background thread and records the timestamp.
     *
     * @return true if a new yt-dlp binary was downloaded and installed.
     */
    public static boolean autoUpdateIfNeeded(Context context, long minIntervalMs) {
        Context appContext = context.getApplicationContext();
        long now = System.currentTimeMillis();
        long last = DownloadHistoryStore.getLastYtDlpUpdateMs(appContext);
        if (last > 0L && (now - last) < minIntervalMs) {
            return false;
        }
        synchronized (UPDATE_LOCK) {
            long refreshedLast = DownloadHistoryStore.getLastYtDlpUpdateMs(appContext);
            long currentNow = System.currentTimeMillis();
            if (refreshedLast > 0L && (currentNow - refreshedLast) < minIntervalMs) {
                return false;
            }
            try {
                ensureInitialized(appContext);
                YoutubeDL.UpdateStatus status = YoutubeDL.getInstance().updateYoutubeDL(
                        appContext,
                        YoutubeDL.UpdateChannel._STABLE
                );
                DownloadHistoryStore.setLastYtDlpUpdateMs(appContext, System.currentTimeMillis());
                return status == YoutubeDL.UpdateStatus.DONE;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    /**
     * Automatic recovery update invoked when a download fails due to an outdated extractor.
     * Tries STABLE first, and if already up to date, tries NIGHTLY to pick up fresh YouTube/Instagram fixes.
     *
     * @return true if yt-dlp was actually updated and the caller should retry the download.
     */
    public static boolean updateForErrorRecovery(Context context) {
        Context appContext = context.getApplicationContext();
        synchronized (UPDATE_LOCK) {
            try {
                ensureInitialized(appContext);
                YoutubeDL.UpdateStatus stableStatus = YoutubeDL.getInstance().updateYoutubeDL(
                        appContext,
                        YoutubeDL.UpdateChannel._STABLE
                );
                if (stableStatus == YoutubeDL.UpdateStatus.DONE) {
                    DownloadHistoryStore.setLastYtDlpUpdateMs(appContext, System.currentTimeMillis());
                    return true;
                }
                YoutubeDL.UpdateStatus nightlyStatus = YoutubeDL.getInstance().updateYoutubeDL(
                        appContext,
                        YoutubeDL.UpdateChannel._NIGHTLY
                );
                DownloadHistoryStore.setLastYtDlpUpdateMs(appContext, System.currentTimeMillis());
                return nightlyStatus == YoutubeDL.UpdateStatus.DONE;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    public static YoutubeDLResponse executeDownload(Context context, String url, File outputDir,
                                                    boolean audioOnly, int maxQuality,
                                                    String processId,
                                                    final ProgressCallback callback)
            throws YoutubeDLException, InterruptedException, YoutubeDL.CanceledException {
        ensureInitialized(context);
        File cacheDir = new File(context.getApplicationContext().getCacheDir(), "ytdlp_cache");
        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }
        YoutubeDLRequest request = YtDlpCommandBuilder.createRequest(
                url, outputDir, cacheDir, audioOnly, maxQuality);

        Function3<Float, Long, String, Unit> ytCallback = new Function3<Float, Long, String, Unit>() {
            @Override
            public Unit invoke(Float progress, Long etaInSeconds, String line) {
                if (callback != null) {
                    float p = progress != null ? progress : -1f;
                    long eta = etaInSeconds != null ? etaInSeconds : -1L;
                    callback.onProgress(p, eta, line != null ? line : "");
                }
                return Unit.INSTANCE;
            }
        };

        return YoutubeDL.getInstance().execute(request, processId, ytCallback);
    }

    public static void cancelProcess(String processId) {
        if (processId == null || processId.isEmpty()) {
            return;
        }
        try {
            YoutubeDL.getInstance().destroyProcessById(processId);
        } catch (Exception ignored) {
        }
    }

    public static YoutubeDL.UpdateStatus updateBinary(Context context) throws YoutubeDLException {
        Context appContext = context.getApplicationContext();
        synchronized (UPDATE_LOCK) {
            ensureInitialized(appContext);
            YoutubeDL.UpdateStatus status = YoutubeDL.getInstance().updateYoutubeDL(
                    appContext,
                    YoutubeDL.UpdateChannel._STABLE
            );
            DownloadHistoryStore.setLastYtDlpUpdateMs(appContext, System.currentTimeMillis());
            return status;
        }
    }
}
