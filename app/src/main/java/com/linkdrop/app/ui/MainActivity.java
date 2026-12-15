package com.linkdrop.app.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.linkdrop.app.R;
import com.linkdrop.app.engine.YtDlpEngine;
import com.linkdrop.app.service.DownloadService;
import com.linkdrop.app.service.DownloadStateBus;
import com.linkdrop.app.storage.DownloadHistoryStore;
import com.linkdrop.app.util.FormatUtils;
import com.linkdrop.app.util.UrlUtils;
import com.yausername.youtubedl_android.YoutubeDL;

import java.util.List;

/**
 * Minimalist single-screen UI for SnapMidias.
 * Zero background tasks, supports 1-tap SnapTube-style Share sheet, adaptive dark/light themes.
 */
public final class MainActivity extends Activity implements DownloadStateBus.Listener {

    private static final int REQ_STORAGE_PERM = 201;
    private static final int REQ_NOTIF_PERM = 202;

    private EditText etUrl;
    private TextView tvStatusPill;
    private TextView tvPlatformBadge;
    private TextView tabVideo;
    private TextView tabAudio;
    private TextView chipQ1;
    private TextView chipQ2;
    private TextView chipQ3;
    private TextView chipQ4;
    private TextView btnDownload;
    private TextView tvError;

    private View cardProgress;
    private TextView tvActiveTitle;
    private TextView tvActiveStatus;
    private ProgressBar progressBar;
    private TextView btnCancel;

    private LinearLayout historyContainer;
    private TextView tvEmptyHistory;
    private TextView btnClearHistory;

    private Dialog quickShareDialog;

    private boolean audioOnly = false;
    private int selectedQuality = 0; // Video: 0=best, 1080, 720, 480; Audio: 0=320k, 1=128k
    private boolean isWorking = false;

    private String pendingUrl;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        setupListeners();
        updateFormatUI();
        refreshHistory();
        handleIncomingIntent(getIntent());
        warmUpEngineAndAutoUpdate();
    }

    /**
     * Pre-unpacks yt-dlp/FFmpeg/aria2c on app open so downloads start immediately,
     * and auto-updates yt-dlp (first launch or every 72h) ONLY while the app is open.
     * Exits immediately once complete -> 0% background battery drain when idle.
     */
    private void warmUpEngineAndAutoUpdate() {
        final long lastUpdate = DownloadHistoryStore.getLastYtDlpUpdateMs(this);
        final boolean needsUpdate = (lastUpdate == 0L)
                || (System.currentTimeMillis() - lastUpdate >= YtDlpEngine.AUTO_UPDATE_INTERVAL_MS);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    YtDlpEngine.ensureInitialized(getApplicationContext());
                    if (!needsUpdate) {
                        return;
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isWorking && !isFinishing()) {
                                tvStatusPill.setText(R.string.status_updating);
                                tvStatusPill.setBackgroundResource(R.drawable.bg_pill_working);
                                tvStatusPill.setTextColor(getColor(R.color.text_primary));
                            }
                        }
                    });
                    final boolean updated = YtDlpEngine.autoUpdateIfNeeded(
                            getApplicationContext(), YtDlpEngine.AUTO_UPDATE_INTERVAL_MS);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isWorking && !isFinishing()) {
                                tvStatusPill.setText(R.string.status_idle);
                                tvStatusPill.setBackgroundResource(R.drawable.bg_pill_idle);
                                tvStatusPill.setTextColor(getColor(R.color.success));
                                if (updated) {
                                    Toast.makeText(MainActivity.this,
                                            R.string.toast_ytdlp_updated, Toast.LENGTH_SHORT).show();
                                }
                            }
                        }
                    });
                } catch (Exception ignored) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isWorking && !isFinishing()) {
                                tvStatusPill.setText(R.string.status_idle);
                                tvStatusPill.setBackgroundResource(R.drawable.bg_pill_idle);
                                tvStatusPill.setTextColor(getColor(R.color.success));
                            }
                        }
                    });
                }
            }
        }, "SnapMidias-WarmUp").start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        DownloadStateBus.setListener(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        DownloadStateBus.setListener(null);
    }

    @Override
    protected void onDestroy() {
        dismissQuickShareDialog();
        super.onDestroy();
    }

    private void bindViews() {
        etUrl = findViewById(R.id.etUrl);
        tvStatusPill = findViewById(R.id.tvStatusPill);
        tvPlatformBadge = findViewById(R.id.tvPlatformBadge);
        tabVideo = findViewById(R.id.tabVideo);
        tabAudio = findViewById(R.id.tabAudio);
        chipQ1 = findViewById(R.id.chipQ1);
        chipQ2 = findViewById(R.id.chipQ2);
        chipQ3 = findViewById(R.id.chipQ3);
        chipQ4 = findViewById(R.id.chipQ4);
        btnDownload = findViewById(R.id.btnDownload);
        tvError = findViewById(R.id.tvError);

        cardProgress = findViewById(R.id.cardProgress);
        tvActiveTitle = findViewById(R.id.tvActiveTitle);
        tvActiveStatus = findViewById(R.id.tvActiveStatus);
        progressBar = findViewById(R.id.progressBar);
        btnCancel = findViewById(R.id.btnCancel);

        historyContainer = findViewById(R.id.historyContainer);
        tvEmptyHistory = findViewById(R.id.tvEmptyHistory);
        btnClearHistory = findViewById(R.id.btnClearHistory);
    }

    private void setupListeners() {
        ImageButton btnSettings = findViewById(R.id.btnSettings);
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSettingsDialog();
            }
        });

        findViewById(R.id.btnPaste).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pasteFromClipboard();
            }
        });

        findViewById(R.id.btnClear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etUrl.setText("");
                hideError();
            }
        });

        etUrl.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updatePlatformBadge(s != null ? s.toString() : "");
                hideError();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        etUrl.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    onDownloadClicked();
                    return true;
                }
                return false;
            }
        });

        tabVideo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (audioOnly) {
                    audioOnly = false;
                    selectedQuality = 0;
                    updateFormatUI();
                }
            }
        });

        tabAudio.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!audioOnly) {
                    audioOnly = true;
                    selectedQuality = 0;
                    updateFormatUI();
                }
            }
        });

        chipQ1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedQuality = 0;
                updateQualityChips();
            }
        });

        chipQ2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedQuality = audioOnly ? 1 : 1080;
                updateQualityChips();
            }
        });

        chipQ3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedQuality = 720;
                updateQualityChips();
            }
        });

        chipQ4.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedQuality = 480;
                updateQualityChips();
            }
        });

        btnDownload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onDownloadClicked();
            }
        });

        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                DownloadService.cancelDownload(MainActivity.this);
            }
        });

        btnClearHistory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                DownloadHistoryStore.clear(MainActivity.this);
                refreshHistory();
            }
        });
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_SEND.equals(intent.getAction()) && "text/plain".equals(intent.getType())) {
            String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
            String url = UrlUtils.extractFirstUrl(shared);
            if (url != null) {
                etUrl.setText(url);
                etUrl.setSelection(url.length());
                etUrl.requestFocus();
                updatePlatformBadge(url);
                hideError();
                if (!isWorking) {
                    showQuickShareSheet(url);
                }
            }
        }
    }

    /**
     * SnapTube-style minimalist bottom sheet allowing 1-tap Video (MP4) or Audio (MP3 320kbps) download.
     */
    private void showQuickShareSheet(final String url) {
        dismissQuickShareDialog();

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View sheetView = LayoutInflater.from(this).inflate(R.layout.dialog_quick_share, null);
        dialog.setContentView(sheetView);
        dialog.setCanceledOnTouchOutside(true);

        TextView tvQuickPlatform = sheetView.findViewById(R.id.tvQuickPlatform);
        TextView tvQuickUrl = sheetView.findViewById(R.id.tvQuickUrl);
        View btnQuickVideo = sheetView.findViewById(R.id.btnQuickVideo);
        View btnQuickAudio = sheetView.findViewById(R.id.btnQuickAudio);
        View btnQuickCustomize = sheetView.findViewById(R.id.btnQuickCustomize);

        String platform = UrlUtils.detectPlatform(url);
        tvQuickPlatform.setText(platform != null ? platform : "Web");
        tvQuickUrl.setText(url);

        btnQuickVideo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                audioOnly = false;
                selectedQuality = 0; // Melhor qualidade MP4
                updateFormatUI();
                dialog.dismiss();
                startDownloadWithPermissionChecks(url);
            }
        });

        btnQuickAudio.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                audioOnly = true;
                selectedQuality = 0; // MP3 320kbps Alta
                updateFormatUI();
                dialog.dismiss();
                startDownloadWithPermissionChecks(url);
            }
        });

        btnQuickCustomize.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                etUrl.requestFocus();
            }
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
        }

        quickShareDialog = dialog;
        dialog.show();
    }

    private void dismissQuickShareDialog() {
        if (quickShareDialog != null && quickShareDialog.isShowing()) {
            quickShareDialog.dismiss();
        }
        quickShareDialog = null;
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) {
            Toast.makeText(this, R.string.toast_clipboard_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            Toast.makeText(this, R.string.toast_clipboard_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        if (text == null || text.toString().trim().isEmpty()) {
            Toast.makeText(this, R.string.toast_clipboard_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        String raw = text.toString().trim();
        String extracted = UrlUtils.extractFirstUrl(raw);
        String finalVal = extracted != null ? extracted : raw;
        etUrl.setText(finalVal);
        etUrl.setSelection(finalVal.length());
        Toast.makeText(this, R.string.toast_pasted, Toast.LENGTH_SHORT).show();
    }

    private void updatePlatformBadge(String input) {
        String platform = UrlUtils.detectPlatform(input);
        if (platform != null) {
            tvPlatformBadge.setText(platform);
            tvPlatformBadge.setVisibility(View.VISIBLE);
        } else {
            tvPlatformBadge.setVisibility(View.GONE);
        }
    }

    private void updateFormatUI() {
        if (audioOnly) {
            tabAudio.setBackgroundResource(R.drawable.bg_chip_active);
            tabAudio.setTextColor(getColor(R.color.accent_text));
            tabVideo.setBackground(null);
            tabVideo.setTextColor(getColor(R.color.text_secondary));

            chipQ1.setText(R.string.quality_audio_high);
            chipQ2.setText(R.string.quality_audio_compact);
            chipQ3.setVisibility(View.GONE);
            chipQ4.setVisibility(View.GONE);
        } else {
            tabVideo.setBackgroundResource(R.drawable.bg_chip_active);
            tabVideo.setTextColor(getColor(R.color.accent_text));
            tabAudio.setBackground(null);
            tabAudio.setTextColor(getColor(R.color.text_secondary));

            chipQ1.setText(R.string.quality_best);
            chipQ2.setText(R.string.quality_1080);
            chipQ3.setText(R.string.quality_720);
            chipQ4.setText(R.string.quality_480);
            chipQ3.setVisibility(View.VISIBLE);
            chipQ4.setVisibility(View.VISIBLE);
        }
        updateQualityChips();
    }

    private void updateQualityChips() {
        if (audioOnly) {
            styleChip(chipQ1, selectedQuality == 0);
            styleChip(chipQ2, selectedQuality == 1);
        } else {
            styleChip(chipQ1, selectedQuality == 0);
            styleChip(chipQ2, selectedQuality == 1080);
            styleChip(chipQ3, selectedQuality == 720);
            styleChip(chipQ4, selectedQuality == 480);
        }
    }

    private void styleChip(TextView chip, boolean active) {
        chip.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        chip.setTextColor(getColor(active ? R.color.accent_text : R.color.text_secondary));
    }

    private void onDownloadClicked() {
        if (isWorking) {
            return;
        }
        hideError();
        String raw = etUrl.getText() != null ? etUrl.getText().toString().trim() : "";
        if (raw.isEmpty()) {
            showError(getString(R.string.error_empty_url));
            return;
        }
        String url = UrlUtils.extractFirstUrl(raw);
        if (url == null || !UrlUtils.isValidHttpUrl(url)) {
            showError(getString(R.string.error_invalid_url));
            return;
        }
        startDownloadWithPermissionChecks(url);
    }

    private void startDownloadWithPermissionChecks(String url) {
        if (isWorking) {
            return;
        }

        // Legacy storage permission check only for Android 8-9 (API 26-28)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                pendingUrl = url;
                requestPermissions(new String[] { Manifest.permission.WRITE_EXTERNAL_STORAGE }, REQ_STORAGE_PERM);
                return;
            }
        }

        // Optional notification permission on Android 13+ (proceeds either way)
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                pendingUrl = url;
                requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIF_PERM);
                return;
            }
        }

        launchDownload(url);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        String url = pendingUrl;
        pendingUrl = null;
        if (url == null) return;

        if (requestCode == REQ_STORAGE_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                launchDownload(url);
            } else {
                showError("Permissão de armazenamento necessária para salvar na pasta Downloads.");
            }
        } else if (requestCode == REQ_NOTIF_PERM) {
            // Even if user declines notifications, download still works cleanly inside the app
            launchDownload(url);
        }
    }

    private void launchDownload(String url) {
        isWorking = true;
        btnDownload.setEnabled(false);
        btnDownload.setAlpha(0.55f);
        cardProgress.setVisibility(View.VISIBLE);
        tvActiveTitle.setText("Preparando…");
        tvActiveStatus.setText("Iniciando motor yt-dlp sob demanda…");
        progressBar.setIndeterminate(true);
        DownloadService.startDownload(this, url, audioOnly, selectedQuality);
    }

    @Override
    public void onStateChanged(DownloadStateBus.Snapshot snap) {
        switch (snap.status) {
            case WORKING:
                isWorking = true;
                btnDownload.setEnabled(false);
                btnDownload.setAlpha(0.55f);
                cardProgress.setVisibility(View.VISIBLE);
                tvActiveTitle.setText(snap.title.isEmpty() ? "Processando…" : snap.title);
                tvActiveStatus.setText(snap.detail);
                if (snap.progress < 0) {
                    progressBar.setIndeterminate(true);
                } else {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(snap.progress);
                }
                tvStatusPill.setText(R.string.status_working);
                tvStatusPill.setBackgroundResource(R.drawable.bg_pill_working);
                tvStatusPill.setTextColor(getColor(R.color.text_primary));
                break;

            case COMPLETED:
                resetToIdle();
                Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show();
                refreshHistory();
                DownloadStateBus.post(new DownloadStateBus.Snapshot(
                        DownloadStateBus.Status.IDLE, "", "", 0, null));
                break;

            case CANCELLED:
                resetToIdle();
                Toast.makeText(this, R.string.toast_cancelled, Toast.LENGTH_SHORT).show();
                DownloadStateBus.post(new DownloadStateBus.Snapshot(
                        DownloadStateBus.Status.IDLE, "", "", 0, null));
                break;

            case ERROR:
                resetToIdle();
                showError(snap.errorMessage != null ? snap.errorMessage : "Erro ao baixar.");
                DownloadStateBus.post(new DownloadStateBus.Snapshot(
                        DownloadStateBus.Status.IDLE, "", "", 0, null));
                break;

            case IDLE:
            default:
                resetToIdle();
                break;
        }
    }

    private void resetToIdle() {
        isWorking = false;
        btnDownload.setEnabled(true);
        btnDownload.setAlpha(1.0f);
        cardProgress.setVisibility(View.GONE);
        tvStatusPill.setText(R.string.status_idle);
        tvStatusPill.setBackgroundResource(R.drawable.bg_pill_idle);
        tvStatusPill.setTextColor(getColor(R.color.success));
    }

    private void showError(String msg) {
        tvError.setText(msg);
        tvError.setVisibility(View.VISIBLE);
    }

    private void hideError() {
        tvError.setVisibility(View.GONE);
    }

    private void refreshHistory() {
        List<DownloadHistoryStore.HistoryItem> items = DownloadHistoryStore.load(this);
        historyContainer.removeAllViews();

        if (items.isEmpty()) {
            tvEmptyHistory.setVisibility(View.VISIBLE);
            btnClearHistory.setVisibility(View.GONE);
            return;
        }

        tvEmptyHistory.setVisibility(View.GONE);
        btnClearHistory.setVisibility(View.VISIBLE);

        LayoutInflater inflater = LayoutInflater.from(this);
        for (final DownloadHistoryStore.HistoryItem item : items) {
            View row = inflater.inflate(R.layout.item_download, historyContainer, false);
            TextView tvBadge = row.findViewById(R.id.tvBadge);
            TextView tvTitle = row.findViewById(R.id.tvItemTitle);
            TextView tvMeta = row.findViewById(R.id.tvItemMeta);

            boolean isAudio = item.mimeType != null && item.mimeType.startsWith("audio/");
            tvBadge.setText(item.extension);
            tvBadge.setBackgroundResource(isAudio ? R.drawable.bg_badge_audio : R.drawable.bg_badge_video);
            tvBadge.setTextColor(getColor(isAudio ? R.color.badge_audio_fg : R.color.badge_video_fg));

            tvTitle.setText(item.title);
            tvMeta.setText(item.platform + " • " + FormatUtils.formatBytes(item.sizeBytes));

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openMediaItem(item);
                }
            });
            historyContainer.addView(row);
        }
    }

    private void openMediaItem(DownloadHistoryStore.HistoryItem item) {
        if (item.contentUri == null || item.contentUri.isEmpty()) return;
        try {
            Intent viewIntent = new Intent(Intent.ACTION_VIEW);
            viewIntent.setDataAndType(Uri.parse(item.contentUri), item.mimeType);
            viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(viewIntent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.toast_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void showSettingsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        TextView info = new TextView(this);
        info.setText("Pasta de destino: Downloads/LinkDrop\n\n"
                + "Motor de download:\n"
                + "• yt-dlp + FFmpeg + aria2c (embutidos)\n"
                + "• Áudio em MP3 real (320 kbps na opção Alta, 128 kbps na Compacta)\n\n"
                + "Economia de bateria:\n"
                + "• Zero processos, serviços ou alarmes quando inativo.\n"
                + "• O motor só é inicializado sob demanda ao baixar ou atualizar manualmente.");
        info.setTextSize(13f);
        info.setTextColor(getColor(R.color.text_secondary));
        box.addView(info);

        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_title)
                .setView(box)
                .setNeutralButton(R.string.btn_update_ytdlp, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        runManualYtDlpUpdate();
                    }
                })
                .setPositiveButton("Fechar", null)
                .show();
    }

    private void runManualYtDlpUpdate() {
        Toast.makeText(this, R.string.toast_updating_ytdlp, Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final YoutubeDL.UpdateStatus status = YtDlpEngine.updateBinary(getApplicationContext());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (status == YoutubeDL.UpdateStatus.DONE) {
                                Toast.makeText(MainActivity.this, R.string.toast_ytdlp_updated, Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(MainActivity.this, R.string.toast_ytdlp_latest, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            String msg = e.getMessage() != null ? e.getMessage() : "Falha ao atualizar yt-dlp.";
                            Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "SnapMidias-Update").start();
    }
}
