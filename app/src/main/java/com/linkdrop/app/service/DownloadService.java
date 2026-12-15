package com.linkdrop.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.linkdrop.app.R;
import com.linkdrop.app.engine.YtDlpCommandBuilder;
import com.linkdrop.app.engine.YtDlpEngine;
import com.linkdrop.app.storage.DownloadHistoryStore;
import com.linkdrop.app.storage.DownloadStorage;
import com.linkdrop.app.ui.MainActivity;
import com.linkdrop.app.util.FormatUtils;
import com.linkdrop.app.util.UrlUtils;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Strictly on-demand short-lived foreground service powered by yt-dlp + FFmpeg + aria2c.
 *
 * Battery guarantees:
 * - START_NOT_STICKY: Android never restarts it automatically.
 * - Zero timers, zero WakeLocks, zero background polling, zero persistent thread pools.
 * - Lazily initializes yt-dlp/FFmpeg/aria2c only when downloading and immediately calls
 *   stopForeground + stopSelf() in finally as soon as the active download ends.
 */
public final class DownloadService extends Service {

    public static final String ACTION_START = "com.linkdrop.app.action.START";
    public static final String ACTION_CANCEL = "com.linkdrop.app.action.CANCEL";

    public static final String EXTRA_URL = "extra_url";
    public static final String EXTRA_AUDIO_ONLY = "extra_audio_only";
    public static final String EXTRA_MAX_QUALITY = "extra_max_quality";

    private static final String CHANNEL_ID = "linkdrop_downloads";
    private static final int NOTIF_PROGRESS_ID = 1001;
    private static final int NOTIF_RESULT_ID = 1002;

    private final AtomicBoolean isRunning = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile Thread workerThread;
    private volatile String activeProcessId;

    public static void startDownload(Context context, String url, boolean audioOnly, int maxQuality) {
        Intent intent = new Intent(context, DownloadService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_URL, url);
        intent.putExtra(EXTRA_AUDIO_ONLY, audioOnly);
        intent.putExtra(EXTRA_MAX_QUALITY, maxQuality);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void cancelDownload(Context context) {
        Intent intent = new Intent(context, DownloadService.class);
        intent.setAction(ACTION_CANCEL);
        context.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            cancelled.set(true);
            YtDlpEngine.cancelProcess(activeProcessId);
            Thread t = workerThread;
            if (t != null) {
                t.interrupt();
            }
            if (!isRunning.get()) {
                stopForegroundCompat();
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        if (ACTION_START.equals(action)) {
            final String url = intent.getStringExtra(EXTRA_URL);
            final boolean audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false);
            final int maxQuality = intent.getIntExtra(EXTRA_MAX_QUALITY, 0);

            if (url == null || url.trim().isEmpty()) {
                stopSelf();
                return START_NOT_STICKY;
            }

            if (!isRunning.compareAndSet(false, true)) {
                return START_NOT_STICKY;
            }

            cancelled.set(false);
            Notification initialNotif = buildProgressNotification(
                    getString(R.string.app_name), "Preparando motor yt-dlp…", -1);
            startForegroundCompat(initialNotif);

            workerThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    runDownloadJob(url, audioOnly, maxQuality);
                }
            }, "SnapMidias-Worker");
            workerThread.start();
        } else {
            stopSelf();
        }

        return START_NOT_STICKY;
    }

    private void runDownloadJob(String url, final boolean audioOnly, final int maxQuality) {
        File tempDir = new File(getCacheDir(), "dl_" + System.currentTimeMillis());
        tempDir.mkdirs();

        final String platform = UrlUtils.detectPlatform(url) != null
                ? UrlUtils.detectPlatform(url) : "Web";
        final String modeLabel = audioOnly ? "Áudio MP3" : "Vídeo MP4";

        try {
            if (YtDlpEngine.isUpdateRunning()) {
                updateProgress(platform + " • " + modeLabel, "Finalizando atualização da mídia…", -1);
                YtDlpEngine.waitForOngoingUpdate();
            }

            if (!YtDlpEngine.isInitialized()) {
                updateProgress(platform + " • " + modeLabel, "Preparando motor…", -1);
                YtDlpEngine.ensureInitialized(this);
            }

            // If launched straight from Share Sheet before any update check has completed:
            if (DownloadHistoryStore.getLastYtDlpUpdateMs(this) == 0L && !cancelled.get()) {
                updateProgress(platform + " • " + modeLabel, "Atualizando mídia automaticamente…", -1);
                YtDlpEngine.checkAndUpdateOnOpen(this);
            }

            updateProgress(platform + " • " + modeLabel, "Conectando…", -1);

            final long[] lastUpdateMs = new long[] { 0L };
            final YtDlpEngine.ProgressCallback progressCb = new YtDlpEngine.ProgressCallback() {
                @Override
                public void onProgress(float progress, long etaInSeconds, String line) {
                    if (cancelled.get()) {
                        return;
                    }
                    long now = System.currentTimeMillis();
                    boolean isPostProcessing = line.contains("[ExtractAudio]")
                            || line.contains("[Merger]")
                            || line.contains("[VideoRemuxer]");
                    if (!isPostProcessing && now - lastUpdateMs[0] < 200) {
                        return;
                    }
                    lastUpdateMs[0] = now;

                    int pct = isPostProcessing
                            ? 96
                            : (progress >= 0f ? Math.min(95, Math.round(progress * 0.95f)) : -1);
                    String status = YtDlpCommandBuilder.formatProgressLine(
                            line, progress, etaInSeconds, audioOnly, maxQuality);
                    updateProgress(platform + " • " + modeLabel, status, pct);
                }
            };

            long lastUpdateBeforeAttempt = DownloadHistoryStore.getLastYtDlpUpdateMs(this);
            String processId = "snapmidias_" + System.currentTimeMillis();
            activeProcessId = processId;
            try {
                YtDlpEngine.executeDownload(this, url, tempDir, audioOnly, maxQuality, processId, progressCb);
            } catch (com.yausername.youtubedl_android.YoutubeDL.CanceledException e) {
                throw e;
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception firstError) {
                if (cancelled.get()) {
                    throw firstError;
                }
                // Automatic self-heal: if yt-dlp wasn't just updated in the last 30 min,
                // update yt-dlp (STABLE -> NIGHTLY fallback) and retry once automatically.
                long elapsedSinceUpdate = System.currentTimeMillis() - lastUpdateBeforeAttempt;
                if (elapsedSinceUpdate >= YtDlpEngine.RECOVERY_UPDATE_COOLDOWN_MS) {
                    updateProgress(platform + " • " + modeLabel,
                            "Atualizando yt-dlp automaticamente e tentando novamente…", -1);
                    boolean updated = YtDlpEngine.updateForErrorRecovery(this);
                    if (updated && !cancelled.get()) {
                        clearDirectory(tempDir);
                        String retryId = "snapmidias_retry_" + System.currentTimeMillis();
                        activeProcessId = retryId;
                        YtDlpEngine.executeDownload(
                                this, url, tempDir, audioOnly, maxQuality, retryId, progressCb);
                    } else {
                        throw firstError;
                    }
                } else {
                    throw firstError;
                }
            }

            if (cancelled.get()) {
                DownloadStateBus.post(new DownloadStateBus.Snapshot(
                        DownloadStateBus.Status.CANCELLED, "", "", 0, null));
                return;
            }

            File downloadedFile = YtDlpCommandBuilder.findDownloadedMediaFile(tempDir, audioOnly);
            if (downloadedFile == null || !downloadedFile.exists() || downloadedFile.length() == 0) {
                throw new IOException("O download terminou, mas nenhum arquivo de mídia foi gerado.");
            }

            String rawTitle = YtDlpCommandBuilder.extractBaseTitle(
                    downloadedFile, "SnapMidias_" + (System.currentTimeMillis() / 1000L));
            String finalExt = YtDlpCommandBuilder.extractExtension(downloadedFile, audioOnly);
            String safeBase = UrlUtils.sanitizeFilename(rawTitle, "SnapMidias_" + (System.currentTimeMillis() / 1000L));
            String fileName = safeBase + "." + finalExt;
            String mimeType = FormatUtils.mimeTypeForExtension(finalExt);
            long finalSize = downloadedFile.length();

            updateProgress(rawTitle, "Salvando em Downloads/LinkDrop…", 98);
            String contentUri = DownloadStorage.saveToDownloads(this, downloadedFile, fileName, mimeType);

            DownloadHistoryStore.add(this, new DownloadHistoryStore.HistoryItem(
                    rawTitle,
                    platform,
                    finalExt.toUpperCase(Locale.US),
                    mimeType,
                    contentUri,
                    finalSize,
                    System.currentTimeMillis()
            ));

            DownloadStateBus.post(new DownloadStateBus.Snapshot(
                    DownloadStateBus.Status.COMPLETED,
                    rawTitle,
                    "Salvo em Downloads/LinkDrop (" + FormatUtils.formatBytes(finalSize) + ")",
                    100,
                    null
            ));
            notifyCompleted(rawTitle, FormatUtils.formatBytes(finalSize));

        } catch (com.yausername.youtubedl_android.YoutubeDL.CanceledException e) {
            DownloadStateBus.post(new DownloadStateBus.Snapshot(
                    DownloadStateBus.Status.CANCELLED, "", "", 0, null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            DownloadStateBus.post(new DownloadStateBus.Snapshot(
                    DownloadStateBus.Status.CANCELLED, "", "", 0, null));
        } catch (Exception e) {
            if (cancelled.get()) {
                DownloadStateBus.post(new DownloadStateBus.Snapshot(
                        DownloadStateBus.Status.CANCELLED, "", "", 0, null));
            } else {
                String msg = cleanErrorMessage(e.getMessage());
                DownloadStateBus.post(new DownloadStateBus.Snapshot(
                        DownloadStateBus.Status.ERROR, "", "", 0, msg));
            }
        } finally {
            activeProcessId = null;
            deleteRecursively(tempDir);
            isRunning.set(false);
            workerThread = null;
            stopForegroundCompat();
            stopSelf(); // Guaranteed immediate termination -> 0% idle battery
        }
    }

    private static String cleanErrorMessage(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "Falha ao baixar o link. Verifique a conexão ou tente atualizar o yt-dlp nas Opções.";
        }
        String trimmed = raw.trim();
        int errIdx = trimmed.lastIndexOf("ERROR:");
        if (errIdx >= 0) {
            trimmed = trimmed.substring(errIdx + 6).trim();
        }
        if (trimmed.length() > 220) {
            trimmed = trimmed.substring(0, 220) + "…";
        }
        return trimmed;
    }

    private void updateProgress(String title, String detail, int progress) {
        DownloadStateBus.post(new DownloadStateBus.Snapshot(
                DownloadStateBus.Status.WORKING, title, detail, progress, null));
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_PROGRESS_ID, buildProgressNotification(title, detail, progress));
        }
    }

    private void notifyCompleted(String title, String sizeLabel) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        PendingIntent openApp = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification notif = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download_notif)
                .setContentTitle("Download concluído")
                .setContentText(title + " (" + sizeLabel + ")")
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build();
        nm.notify(NOTIF_RESULT_ID, notif);
    }

    private Notification buildProgressNotification(String title, String detail, int progress) {
        PendingIntent openApp = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent cancelIntent = new Intent(this, DownloadService.class);
        cancelIntent.setAction(ACTION_CANCEL);
        PendingIntent cancelPending = PendingIntent.getService(
                this, 1, cancelIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download_notif)
                .setContentTitle(title)
                .setContentText(detail)
                .setContentIntent(openApp)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        null, getString(R.string.btn_cancel), cancelPending).build());

        if (progress < 0) {
            builder.setProgress(100, 0, true);
        } else {
            builder.setProgress(100, Math.min(100, progress), false);
        }
        return builder.build();
    }

    private void ensureNotificationChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription(getString(R.string.notif_channel_desc));
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_PROGRESS_ID, notification);
        }
    }

    private void stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE);
    }

    private static void clearDirectory(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        cancelled.set(true);
        YtDlpEngine.cancelProcess(activeProcessId);
        super.onDestroy();
    }
}
