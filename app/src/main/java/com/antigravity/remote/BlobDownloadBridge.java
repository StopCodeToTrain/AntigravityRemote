package com.antigravity.remote;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * JavascriptInterface bridge that receives base64-encoded blob:/data: downloads
 * from WebView and saves them into the public Downloads directory.
 */
public class BlobDownloadBridge {

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public BlobDownloadBridge(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    @JavascriptInterface
    public void saveBase64File(@Nullable String base64Data, @Nullable String mimeType, @Nullable String fileName) {
        if (TextUtils.isEmpty(base64Data)) {
            showToast(appContext.getString(R.string.download_failed, "Empty data"));
            return;
        }

        String resolvedMime = TextUtils.isEmpty(mimeType) ? "application/octet-stream" : mimeType.trim();
        String cleanBase64 = base64Data;
        int commaIdx = cleanBase64.indexOf(',');
        if (cleanBase64.startsWith("data:") && commaIdx > 0) {
            String header = cleanBase64.substring(5, commaIdx);
            int semiIdx = header.indexOf(';');
            if (semiIdx > 0 && TextUtils.isEmpty(mimeType)) {
                resolvedMime = header.substring(0, semiIdx);
            }
            cleanBase64 = cleanBase64.substring(commaIdx + 1);
        }

        byte[] bytes;
        try {
            bytes = Base64.decode(cleanBase64, Base64.DEFAULT);
        } catch (IllegalArgumentException e) {
            showToast(appContext.getString(R.string.download_failed, e.getMessage()));
            return;
        }

        String safeName = sanitizeFileName(fileName, resolvedMime);

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveWithMediaStore(bytes, resolvedMime, safeName);
            } else {
                saveLegacyExternal(bytes, safeName);
            }
            showToast(appContext.getString(R.string.download_complete, safeName));
        } catch (SecurityException se) {
            showToast(appContext.getString(R.string.storage_permission_required));
        } catch (IOException ioe) {
            showToast(appContext.getString(R.string.download_failed, ioe.getMessage()));
        }
    }

    private void saveWithMediaStore(byte[] bytes, String mimeType, String fileName) throws IOException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return;
        }
        ContentResolver resolver = appContext.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
        values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.Downloads.IS_PENDING, 1);

        Uri itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (itemUri == null) {
            throw new IOException("MediaStore insert failed");
        }

        try (OutputStream out = resolver.openOutputStream(itemUri)) {
            if (out == null) {
                throw new IOException("Cannot open output stream");
            }
            out.write(bytes);
            out.flush();
        } catch (IOException e) {
            resolver.delete(itemUri, null, null);
            throw e;
        }

        values.clear();
        values.put(MediaStore.Downloads.IS_PENDING, 0);
        resolver.update(itemUri, values, null, null);
    }

    @SuppressWarnings("deprecation")
    private void saveLegacyExternal(byte[] bytes, String fileName) throws IOException {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("Missing WRITE_EXTERNAL_STORAGE permission");
        }
        File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (!downloadsDir.exists() && !downloadsDir.mkdirs()) {
            throw new IOException("Cannot create Downloads folder");
        }
        File target = resolveUniqueFile(downloadsDir, fileName);
        try (FileOutputStream fos = new FileOutputStream(target)) {
            fos.write(bytes);
            fos.flush();
        }
    }

    private File resolveUniqueFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        int index = 1;
        while (candidate.exists()) {
            candidate = new File(dir, base + " (" + index + ")" + ext);
            index++;
        }
        return candidate;
    }

    private String sanitizeFileName(@Nullable String rawName, String mimeType) {
        String name = rawName == null ? "" : rawName.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        if (TextUtils.isEmpty(name) || "download".equalsIgnoreCase(name)) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
            name = "antigravity_" + System.currentTimeMillis() + (ext != null ? "." + ext : "");
        }
        return name;
    }

    private void showToast(String msg) {
        mainHandler.post(() -> Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show());
    }

    public static String buildFetchBlobJs(@NonNull String blobUrl, @Nullable String mimeType, @Nullable String suggestedName) {
        String safeUrl = escapeJs(blobUrl);
        String safeMime = escapeJs(mimeType == null ? "" : mimeType);
        String safeName = escapeJs(suggestedName == null ? "" : suggestedName);

        return "(function(){"
                + "fetch('" + safeUrl + "')"
                + ".then(function(r){return r.blob();})"
                + ".then(function(blob){"
                + "var reader=new FileReader();"
                + "reader.onloadend=function(){"
                + "if(window.AndroidBlobBridge){"
                + "window.AndroidBlobBridge.saveBase64File(reader.result, blob.type || '" + safeMime + "', '" + safeName + "');"
                + "}"
                + "};"
                + "reader.readAsDataURL(blob);"
                + "})"
                + ".catch(function(err){"
                + "if(window.AndroidBlobBridge){"
                + "window.AndroidBlobBridge.saveBase64File('', '" + safeMime + "', '" + safeName + "');"
                + "}"
                + "});"
                + "})();";
    }

    private static String escapeJs(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }
}
