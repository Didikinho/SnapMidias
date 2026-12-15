package com.linkdrop.app.storage;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Saves completed media files into Downloads/LinkDrop using MediaStore on Android 10+
 * (zero storage permissions needed) and public Downloads + MediaScanner on Android 8-9.
 */
public final class DownloadStorage {

    public static final String FOLDER_NAME = "LinkDrop";

    private DownloadStorage() {}

    public static String saveToDownloads(Context context, File sourceFile, String fileName,
                                         String mimeType) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return saveWithMediaStore(context, sourceFile, fileName, mimeType);
        }
        return saveLegacyDownloads(context, sourceFile, fileName, mimeType);
    }

    private static String saveWithMediaStore(Context context, File sourceFile, String fileName,
                                             String mimeType) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
        values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
        values.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + File.separator + FOLDER_NAME);
        values.put(MediaStore.Downloads.IS_PENDING, 1);

        Uri itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (itemUri == null) {
            throw new IOException("Não foi possível criar o arquivo em Downloads/LinkDrop.");
        }

        boolean success = false;
        try (InputStream in = new FileInputStream(sourceFile);
             OutputStream out = resolver.openOutputStream(itemUri)) {
            if (out == null) {
                throw new IOException("Não foi possível gravar o arquivo de destino.");
            }
            copyStream(in, out);
            out.flush();
            success = true;
        } finally {
            if (success) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                resolver.update(itemUri, done, null, null);
            } else {
                resolver.delete(itemUri, null, null);
            }
        }
        return itemUri.toString();
    }

    @SuppressWarnings("deprecation")
    private static String saveLegacyDownloads(Context context, File sourceFile, String fileName,
                                              String mimeType) throws IOException {
        File downloadsRoot = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        File targetDir = new File(downloadsRoot, FOLDER_NAME);
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("Não foi possível criar a pasta Downloads/LinkDrop.");
        }

        File targetFile = resolveUniqueFile(targetDir, fileName);
        try (InputStream in = new FileInputStream(sourceFile);
             OutputStream out = new FileOutputStream(targetFile)) {
            copyStream(in, out);
            out.flush();
        }

        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Uri> scannedUri = new AtomicReference<Uri>();
        MediaScannerConnection.scanFile(
                context.getApplicationContext(),
                new String[] { targetFile.getAbsolutePath() },
                new String[] { mimeType },
                new MediaScannerConnection.OnScanCompletedListener() {
                    @Override
                    public void onScanCompleted(String path, Uri uri) {
                        scannedUri.set(uri);
                        latch.countDown();
                    }
                }
        );
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        Uri result = scannedUri.get();
        return result != null ? result.toString() : Uri.fromFile(targetFile).toString();
    }

    private static File resolveUniqueFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            File next = new File(dir, base + " (" + i + ")" + ext);
            if (!next.exists()) {
                return next;
            }
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[32 * 1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
    }
}
