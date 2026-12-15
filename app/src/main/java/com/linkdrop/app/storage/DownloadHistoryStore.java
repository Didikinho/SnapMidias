package com.linkdrop.app.storage;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimalist SharedPreferences persistence for recent downloads and optional settings.
 * Avoids SQLite overhead and performs zero background work.
 */
public final class DownloadHistoryStore {

    private static final String PREFS_NAME = "linkdrop_prefs";
    private static final String KEY_HISTORY = "history_json";
    private static final String KEY_CUSTOM_API = "custom_fallback_api";
    private static final String KEY_LAST_YTDLP_UPDATE = "last_ytdlp_update_ms";
    private static final int MAX_ITEMS = 30;

    public static final class HistoryItem {
        public final String title;
        public final String platform;
        public final String extension;
        public final String mimeType;
        public final String contentUri;
        public final long sizeBytes;
        public final long timestampMs;

        public HistoryItem(String title, String platform, String extension, String mimeType,
                           String contentUri, long sizeBytes, long timestampMs) {
            this.title = title;
            this.platform = platform;
            this.extension = extension;
            this.mimeType = mimeType;
            this.contentUri = contentUri;
            this.sizeBytes = sizeBytes;
            this.timestampMs = timestampMs;
        }
    }

    private DownloadHistoryStore() {}

    public static synchronized List<HistoryItem> load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_HISTORY, "[]");
        List<HistoryItem> items = new ArrayList<HistoryItem>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                items.add(new HistoryItem(
                        o.optString("title", "Arquivo"),
                        o.optString("platform", "Web"),
                        o.optString("ext", "mp4"),
                        o.optString("mime", "video/mp4"),
                        o.optString("uri", ""),
                        o.optLong("size", 0L),
                        o.optLong("ts", 0L)
                ));
            }
        } catch (JSONException ignored) {
        }
        return items;
    }

    public static synchronized void add(Context context, HistoryItem item) {
        List<HistoryItem> items = load(context);
        items.add(0, item);
        while (items.size() > MAX_ITEMS) {
            items.remove(items.size() - 1);
        }
        saveList(context, items);
    }

    public static synchronized void clear(Context context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_HISTORY)
                .apply();
    }

    public static String getCustomFallbackApi(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM_API, "");
    }

    public static void setCustomFallbackApi(Context context, String url) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CUSTOM_API, url != null ? url.trim() : "")
                .apply();
    }

    public static long getLastYtDlpUpdateMs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_YTDLP_UPDATE, 0L);
    }

    public static void setLastYtDlpUpdateMs(Context context, long timestampMs) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_YTDLP_UPDATE, timestampMs)
                .apply();
    }

    private static void saveList(Context context, List<HistoryItem> items) {
        JSONArray array = new JSONArray();
        for (HistoryItem item : items) {
            try {
                JSONObject o = new JSONObject();
                o.put("title", item.title);
                o.put("platform", item.platform);
                o.put("ext", item.extension);
                o.put("mime", item.mimeType);
                o.put("uri", item.contentUri);
                o.put("size", item.sizeBytes);
                o.put("ts", item.timestampMs);
                array.put(o);
            } catch (JSONException ignored) {
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_HISTORY, array.toString())
                .apply();
    }
}
