package com.linkdrop.app.engine;

import android.content.Context;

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
 * Lazy on-demand wrapper around yausername/youtubedl-android (library + ffmpeg + aria2c).
 * Initializes native runtimes only when the user actually initiates a download or update,
 * ensuring 0% background battery usage when idle.
 */
public final class YtDlpEngine {

    public interface ProgressCallback {
        void onProgress(float progress, long etaInSeconds, String line);
    }

    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final Object INIT_LOCK = new Object();

    private YtDlpEngine() {}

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

    public static YoutubeDLResponse executeDownload(Context context, String url, File outputDir,
                                                    boolean audioOnly, int maxQuality,
                                                    String processId,
                                                    final ProgressCallback callback)
            throws YoutubeDLException, InterruptedException, YoutubeDL.CanceledException {
        ensureInitialized(context);
        YoutubeDLRequest request = YtDlpCommandBuilder.createRequest(
                url, outputDir, audioOnly, maxQuality);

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
        ensureInitialized(context);
        return YoutubeDL.getInstance().updateYoutubeDL(
                context.getApplicationContext(),
                YoutubeDL.UpdateChannel._STABLE
        );
    }
}
