package app.revanced.extension.instagram.direct.viewonce;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Extension injected into the view-once media success callback.
 * Navigates: callback → controller → contentHolder → ImageView → save bitmap.
 * For videos: finds VideoUrlImpl → extracts URL → downloads.
 */
public final class PersistViewOnceMediaPatch {

    private static final String TAG = "RV-ViewOnce";
    private static final Handler handler = new Handler(Looper.getMainLooper());

    /**
     * Called from the patched success callback method.
     * @param callbackInstance the callback object (has fields pointing to the controller)
     */
    public static void onViewOnceMediaLoaded(Object callbackInstance) {
        Log.i(TAG, "onViewOnceMediaLoaded: callback fired, class=" + callbackInstance.getClass().getName());

        // Post delayed to ensure the bitmap is fully rendered
        handler.postDelayed(() -> {
            try {
                Object controller = findController(callbackInstance);
                if (controller == null) {
                    Log.e(TAG, "Controller not found");
                    return;
                }
                Log.i(TAG, "Found controller: " + controller.getClass().getName());

                // Try to save photo first
                boolean savedPhoto = trySavePhoto(controller);

                // Try to save video
                if (!savedPhoto) {
                    trySaveVideo(controller);
                }
            } catch (Exception e) {
                Log.e(TAG, "onViewOnceMediaLoaded error: " + e.getMessage());
            }
        }, 1500);
    }

    /**
     * Navigate from callback to DirectVisualMessageViewerController.
     * Searches up to 2 levels deep in the object graph.
     */
    private static Object findController(Object callback) {
        String controllerName = "com.instagram.direct.visual.DirectVisualMessageViewerController";
        try {
            // Level 1: check direct fields
            for (Field f : callback.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                Object val = f.get(callback);
                if (val == null) continue;

                if (val.getClass().getName().equals(controllerName)) {
                    return val;
                }

                // Level 2: check fields of fields
                for (Field f2 : val.getClass().getDeclaredFields()) {
                    try {
                        f2.setAccessible(true);
                        if (f2.getType().getName().equals(controllerName)) {
                            Object controller = f2.get(val);
                            if (controller != null) return controller;
                        }
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "findController error: " + e.getMessage());
        }
        return null;
    }

    private static boolean trySavePhoto(Object controller) {
        try {
            // controller.contentHolder (non-obfuscated field)
            Field contentHolderField = controller.getClass().getDeclaredField("contentHolder");
            contentHolderField.setAccessible(true);
            Object contentHolder = contentHolderField.get(controller);
            if (contentHolder == null) {
                Log.w(TAG, "contentHolder is null");
                return false;
            }

            // Find IgProgressImageView in contentHolder
            Object progressImageView = findFieldByTypeName(contentHolder, "IgProgressImageView");
            if (progressImageView == null) {
                // Fallback: find any ImageView
                progressImageView = findFieldByTypeName(contentHolder, "ImageView");
            }
            if (progressImageView == null) {
                Log.w(TAG, "No ImageView found in contentHolder");
                return false;
            }

            // Find the actual ImageView (might be nested)
            ImageView imageView = null;
            if (progressImageView instanceof ImageView) {
                imageView = (ImageView) progressImageView;
            } else {
                // Try to find IgImageView inside
                Object igImageView = findFieldByTypeName(progressImageView, "IgImageView");
                if (igImageView == null) {
                    igImageView = findFieldByTypeName(progressImageView, "ImageView");
                }
                if (igImageView instanceof ImageView) {
                    imageView = (ImageView) igImageView;
                }
            }

            if (imageView == null) {
                Log.w(TAG, "Could not resolve ImageView");
                return false;
            }

            Drawable drawable = imageView.getDrawable();
            if (drawable == null) {
                Log.w(TAG, "Drawable is null");
                return false;
            }

            Log.i(TAG, "ImageView: " + imageView.getWidth() + "x" + imageView.getHeight()
                    + " drawable=" + drawable.getClass().getName());

            Bitmap bitmap = null;

            if (drawable instanceof BitmapDrawable) {
                bitmap = ((BitmapDrawable) drawable).getBitmap();
            }

            if (bitmap == null) {
                int w = imageView.getWidth();
                int h = imageView.getHeight();
                if (w > 0 && h > 0) {
                    bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bitmap);
                    imageView.draw(canvas);
                }
            }

            if (bitmap != null && !bitmap.isRecycled()) {
                saveBitmap(bitmap);
                return true;
            }
        } catch (NoSuchFieldException e) {
            Log.w(TAG, "contentHolder field not found: " + e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "trySavePhoto error: " + e.getMessage());
        }
        return false;
    }

    private static void trySaveVideo(Object controller) {
        try {
            // Search all fields recursively for VideoUrlImpl
            String videoUrl = findVideoUrl(controller, 0);
            if (videoUrl != null) {
                Log.i(TAG, "Found video URL, downloading...");
                downloadVideo(videoUrl);
            } else {
                Log.w(TAG, "No video URL found");
            }
        } catch (Exception e) {
            Log.e(TAG, "trySaveVideo error: " + e.getMessage());
        }
    }

    private static String findVideoUrl(Object obj, int depth) {
        if (obj == null || depth > 4) return null;
        try {
            for (Field f : obj.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                Object val = f.get(obj);
                if (val == null) continue;

                if (val.getClass().getName().contains("VideoUrlImpl")
                        || val.getClass().getName().contains("VideoUrl")) {
                    // Extract URL string from this object
                    for (Field urlField : val.getClass().getDeclaredFields()) {
                        if (urlField.getType() == String.class) {
                            urlField.setAccessible(true);
                            String url = (String) urlField.get(val);
                            if (url != null && url.startsWith("http")) {
                                return url;
                            }
                        }
                    }
                    // Check superclass
                    if (val.getClass().getSuperclass() != null) {
                        for (Field urlField : val.getClass().getSuperclass().getDeclaredFields()) {
                            if (urlField.getType() == String.class) {
                                urlField.setAccessible(true);
                                String url = (String) urlField.get(val);
                                if (url != null && url.startsWith("http")) {
                                    return url;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "findVideoUrl depth=" + depth + " error: " + e.getMessage());
        }
        return null;
    }

    private static Object findFieldByTypeName(Object obj, String typeNamePart) {
        try {
            for (Field f : obj.getClass().getDeclaredFields()) {
                if (f.getType().getName().contains(typeNamePart)) {
                    f.setAccessible(true);
                    return f.get(obj);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "findFieldByTypeName(" + typeNamePart + ") error: " + e.getMessage());
        }
        return null;
    }

    private static void saveBitmap(Bitmap bitmap) {
        try {
            File dir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "InstagramViewOnce");
            if (!dir.exists()) dir.mkdirs();
            String filename = "viewonce_" + System.currentTimeMillis() + ".webp";
            File file = new File(dir, filename);
            FileOutputStream fos = new FileOutputStream(file);
            try {
                bitmap.compress(Bitmap.CompressFormat.WEBP, 100, fos);
                fos.flush();
                Log.i(TAG, "Photo saved: " + file.getAbsolutePath());
            } finally {
                fos.close();
            }
        } catch (Exception e) {
            Log.e(TAG, "saveBitmap error: " + e.getMessage());
        }
    }

    private static void downloadVideo(final String videoUrl) {
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(videoUrl).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.connect();
                if (conn.getResponseCode() != 200) {
                    Log.e(TAG, "Video download failed: HTTP " + conn.getResponseCode());
                    return;
                }
                File dir = new File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "InstagramViewOnce");
                if (!dir.exists()) dir.mkdirs();
                String filename = "viewonce_" + System.currentTimeMillis() + ".mp4";
                File file = new File(dir, filename);
                InputStream is = conn.getInputStream();
                try {
                    FileOutputStream fos = new FileOutputStream(file);
                    try {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = is.read(buf)) > 0) {
                            fos.write(buf, 0, len);
                        }
                        fos.flush();
                        Log.i(TAG, "Video saved: " + file.getAbsolutePath());
                    } finally {
                        fos.close();
                    }
                } finally {
                    is.close();
                    conn.disconnect();
                }
            } catch (Exception e) {
                Log.e(TAG, "downloadVideo error: " + e.getMessage());
            }
        }).start();
    }
}
