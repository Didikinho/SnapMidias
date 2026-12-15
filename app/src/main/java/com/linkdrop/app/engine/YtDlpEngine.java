package com.linkdrop.app.engine;

import android.content.Context;

import com.linkdrop.app.storage.DownloadHistoryStore;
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
 * Thread-safe wrapper around yausername/youtubedl-android (library + ffmpeg) with:
 * - Mutual exclusion between yt-dlp binary updates and active downloads (eliminates race condition errors)
 * - Automatic update check every time the app is opened (0% background battery when closed)
 * - Automatic recovery update (STABLE -> NIGHTLY fallback) if a download fails due to outdated extractors
 */
public final class YtDlpEngine {

    public static final long RECOVERY_UPDATE_COOLDOWN_MS = 10L * 60L * 1000L; // 10 minutes

    public enum CheckResult {
        UPDATED,
        UP_TO_DATE,
        FAILED
    }

    public interface ProgressCallback {
        void onProgress(float progress, long etaInSeconds, String line);
    }

    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean UPDATE_RUNNING = new AtomicBoolean(false);
    private static final Object INIT_LOCK = new Object();
    private static final Object UPDATE_LOCK = new Object();

    private YtDlpEngine() {}

    public static boolean isInitialized() {
        return INITIALIZED.get();
    }

    public static boolean isUpdateRunning() {
        return UPDATE_RUNNING.get();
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
            INITIALIZED.set(true);
        }
    }

    /**
     * Blocks briefly only if an in-flight yt-dlp binary update is currently writing to disk,
     * preventing "Text file busy" or corrupted-binary failures on the first download attempt.
     */
    public static void waitForOngoingUpdate() {
        if (!UPDATE_RUNNING.get()) {
            return;
        }
        synchronized (UPDATE_LOCK) {
            // Acquiring UPDATE_LOCK guarantees the active update has finished writing the binary.
        }
    }

    /**
     * Runs on every app open: initializes yt-dlp + FFmpeg and checks if a newer yt-dlp is available.
     * If outdated, updates automatically. If already current, returns UP_TO_DATE.
     */
    public static CheckResult checkAndUpdateOnOpen(Context context) {
        Context appContext = context.getApplicationContext();
        synchronized (UPDATE_LOCK) {
            UPDATE_RUNNING.set(true);
            try {
                ensureInitialized(appContext);
                YoutubeDL.UpdateStatus status = YoutubeDL.getInstance().updateYoutubeDL(
                        appContext,
                        YoutubeDL.UpdateChannel._STABLE
                );
                DownloadHistoryStore.setLastYtDlpUpdateMs(appContext, System.currentTimeMillis());
                return status == YoutubeDL.UpdateStatus.DONE
                        ? CheckResult.UPDATED
                        : CheckResult.UP_TO_DATE;
            } catch (Exception ignored) {
                return CheckResult.FAILED;
            } finally {
                UPDATE_RUNNING.set(false);
            }
        }
    }

    /**
     * Automatic recovery update invoked if a download fails due to an outdated extractor.
     * Tries STABLE first, then NIGHTLY as fallback.
     */
    public static boolean updateForErrorRecovery(Context context) {
        Context appContext = context.getApplicationContext();
        synchronized (UPDATE_LOCK) {
            UPDATE_RUNNING.set(true);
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
            } finally {
                UPDATE_RUNNING.set(false);
            }
        }
    }

    public static YoutubeDLResponse executeDownload(Context context, String url, File outputDir,
                                                    boolean audioOnly, int maxQuality,
                                                    String processId,
                                                    final ProgressCallback callback)
            throws YoutubeDLException, InterruptedException, YoutubeDL.CanceledException {
        waitForOngoingUpdate();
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
}
