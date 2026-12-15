package com.linkdrop.app.service;

import android.os.Handler;
import android.os.Looper;

/**
 * Lightweight in-process state bus between DownloadService and MainActivity.
 * Avoids BroadcastReceivers and leaks zero resources when idle.
 */
public final class DownloadStateBus {

    public enum Status {
        IDLE,
        WORKING,
        COMPLETED,
        CANCELLED,
        ERROR
    }

    public static final class Snapshot {
        public final Status status;
        public final String title;
        public final String detail;
        public final int progress;       // 0..100, or -1 for indeterminate
        public final String errorMessage;

        public Snapshot(Status status, String title, String detail, int progress, String errorMessage) {
            this.status = status;
            this.title = title;
            this.detail = detail;
            this.progress = progress;
            this.errorMessage = errorMessage;
        }
    }

    public interface Listener {
        void onStateChanged(Snapshot snapshot);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Snapshot current = new Snapshot(Status.IDLE, "", "", 0, null);
    private static volatile Listener activeListener;

    private DownloadStateBus() {}

    public static Snapshot getCurrent() {
        return current;
    }

    public static void setListener(Listener listener) {
        activeListener = listener;
        if (listener != null) {
            final Snapshot snap = current;
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    Listener l = activeListener;
                    if (l != null) {
                        l.onStateChanged(snap);
                    }
                }
            });
        }
    }

    public static void post(final Snapshot snapshot) {
        current = snapshot;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                Listener l = activeListener;
                if (l != null) {
                    l.onStateChanged(snapshot);
                }
            }
        });
    }
}
