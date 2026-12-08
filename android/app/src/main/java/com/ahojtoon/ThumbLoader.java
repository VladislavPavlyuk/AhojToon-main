package com.ahojtoon;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.zip.CRC32;

/**
 * One preview per video. Uses the NAS frame when each file has its own JPEG,
 * and pulls a frame from the file itself when File Station would show the same icon everywhere.
 */
final class ThumbLoader {
    private static final int REJECT = 0;
    private static final int USE_TRUSTED = 1;
    private static final int USE_OPTIMISTIC = 2;
    private static final int PREFIX_CAP = 16 * 1024 * 1024;

    private final Activity activity;
    private final QnapClient client;
    private final Runnable onGenericIcons;
    private final File dir;
    private final LruCache<String, Bitmap> memory;
    private final ExecutorService pool;
    private final Set<String> inflight = new HashSet<String>();
    private final Map<String, Target> targets = new HashMap<String, Target>();
    private final Object gate = new Object();
    private final Object grabLock = new Object();

    private volatile boolean alive = true;
    private boolean haveSample;
    private boolean generic;
    private boolean diverse;
    private int sampleCrc;

    ThumbLoader(Activity activity, QnapClient client, Runnable onGenericIcons) {
        this.activity = activity;
        this.client = client;
        this.onGenericIcons = onGenericIcons;
        dir = new File(activity.getCacheDir(), "shots");
        dir.mkdirs();
        int budget = (int) Math.min(8 * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8);
        memory = new LruCache<String, Bitmap>(Math.max(budget, 2 * 1024 * 1024)) {
            protected int sizeOf(String key, Bitmap value) {
                return value.getRowBytes() * value.getHeight();
            }
        };
        pool = Executors.newFixedThreadPool(2, new ThreadFactory() {
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "AhojShot");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            }
        });
    }

    void shutdown() {
        alive = false;
        pool.shutdownNow();
    }

    void clear(ImageView image, View placeholder, View badge) {
        detach(image, null);
        image.setTag(null);
        image.setImageDrawable(null);
        image.setVisibility(View.GONE);
        if (placeholder != null) {
            placeholder.setVisibility(View.VISIBLE);
        }
        if (badge != null) {
            badge.setVisibility(View.GONE);
        }
    }

    void bindFolder(String path, ImageView image, View placeholder, View badge) {
        bind(path, image, placeholder, badge, true);
    }

    void bind(String path, ImageView image, View placeholder, View badge) {
        bind(path, image, placeholder, badge, false);
    }

    private void bind(final String path, final ImageView image, final View placeholder, final View badge, final boolean folder) {
        detach(image, path);
        Target target = new Target();
        target.image = image;
        target.placeholder = placeholder;
        target.badge = badge;
        synchronized (targets) {
            targets.put(path, target);
        }
        image.setTag(path);
        Bitmap hit = memory.get(path);
        if (hit != null && !hit.isRecycled()) {
            apply(image, placeholder, badge, hit);
            return;
        }
        image.setImageDrawable(null);
        image.setVisibility(View.GONE);
        if (placeholder != null) {
            placeholder.setVisibility(View.VISIBLE);
        }
        if (badge != null) {
            badge.setVisibility(View.GONE);
        }
        synchronized (inflight) {
            if (!inflight.add(path)) {
                return;
            }
        }
        try {
            pool.execute(new Runnable() {
                public void run() {
                    try {
                        load(path, folder);
                    } finally {
                        synchronized (inflight) {
                            inflight.remove(path);
                        }
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            synchronized (inflight) {
                inflight.remove(path);
            }
        }
    }

    private void load(String path, boolean folder) {
        if (!alive) {
            return;
        }
        Bitmap cached = readDisk(path);
        if (cached != null) {
            memory.put(path, cached);
            show(cached, path);
            return;
        }
        String filePath = path;
        if (folder) {
            try {
                filePath = client.sampleVideo(path);
            } catch (Exception e) {
                return;
            }
            if (filePath == null || filePath.length() == 0) {
                return;
            }
        }
        String parent = QnapClient.dirname(filePath);
        String name = QnapClient.basename(filePath);
        byte[] api = client.fetchThumb(parent, name);
        int verdict = isJpeg(api) ? noteApiThumb(api) : REJECT;
        Bitmap optimistic = null;
        if (verdict == USE_TRUSTED || verdict == USE_OPTIMISTIC) {
            Bitmap bmp = decode(api);
            if (bmp != null && keep(path, bmp, verdict == USE_TRUSTED)) {
                show(bmp, path);
                if (verdict == USE_TRUSTED) {
                    return;
                }
                optimistic = bmp;
            }
        }
        if (optimistic == null) {
            byte[] stored = client.fetchStoredThumb(parent, name);
            if (isJpeg(stored)) {
                Bitmap bmp = decode(stored);
                if (bmp != null && keep(path, bmp, true)) {
                    show(bmp, path);
                    return;
                }
            }
        }
        synchronized (gate) {
            if (diverse && optimistic != null) {
                writeDisk(path, optimistic);
                return;
            }
        }
        String url = client.fileUrl(parent, name);
        Bitmap frame = url == null ? null : extract(filePath, url);
        synchronized (gate) {
            if (diverse && optimistic != null) {
                writeDisk(path, optimistic);
                if (frame != null) {
                    frame.recycle();
                }
                return;
            }
        }
        if (frame != null && keep(path, frame, true)) {
            show(frame, path);
        }
    }

    /** @return false when this bitmap was dropped because every NAS preview was the same icon */
    private boolean keep(String path, Bitmap bmp, boolean durable) {
        synchronized (gate) {
            if (generic && !durable) {
                bmp.recycle();
                return false;
            }
            memory.put(path, bmp);
        }
        if (durable) {
            writeDisk(path, bmp);
        }
        return true;
    }

    private int noteApiThumb(byte[] data) {
        int crc = crc(data);
        boolean fire = false;
        int verdict;
        synchronized (gate) {
            if (generic) {
                verdict = REJECT;
            } else if (diverse) {
                verdict = USE_TRUSTED;
            } else if (!haveSample) {
                haveSample = true;
                sampleCrc = crc;
                verdict = USE_OPTIMISTIC;
            } else if (crc == sampleCrc) {
                generic = true;
                memory.evictAll();
                fire = true;
                verdict = REJECT;
            } else {
                diverse = true;
                verdict = USE_TRUSTED;
            }
        }
        if (fire && onGenericIcons != null) {
            activity.runOnUiThread(onGenericIcons);
        }
        return verdict;
    }

    private Bitmap extract(String path, String url) {
        synchronized (grabLock) {
            if (!alive) {
                return null;
            }
            File tmp = new File(activity.getCacheDir(), "grab-" + sha1(path) + "." + extOf(path));
            FileInputStream fis = null;
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                if (!downloadPrefix(url, tmp)) {
                    return null;
                }
                fis = new FileInputStream(tmp);
                retriever.setDataSource(fis.getFD(), 0, tmp.length());
                return firstGoodFrame(retriever, path);
            } catch (Exception e) {
                return null;
            } finally {
                try {
                    retriever.release();
                } catch (Exception ignored) {
                }
                if (fis != null) {
                    try {
                        fis.close();
                    } catch (Exception ignored) {
                    }
                }
                tmp.delete();
            }
        }
    }

    private static Bitmap firstGoodFrame(MediaMetadataRetriever retriever, String path) {
        long durUs = 0;
        try {
            String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (duration != null && duration.length() > 0) {
                durUs = Long.parseLong(duration) * 1000L;
            }
        } catch (Exception ignored) {
        }
        int salt = path.hashCode() & 0x7fffffff;
        long hashed = (15L + (salt % 40)) * 1000000L;
        if (durUs > 4000000L && hashed >= durUs) {
            hashed = durUs / 2;
        }
        long[] times = new long[] {
                hashed,
                20L * 1000000L,
                8L * 1000000L,
                3L * 1000000L,
                1000000L,
                0L
        };
        Bitmap fallback = null;
        for (int i = 0; i < times.length; i++) {
            Bitmap frame = null;
            try {
                frame = retriever.getFrameAtTime(times[i], MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            } catch (Exception ignored) {
            }
            if (frame == null) {
                continue;
            }
            if (!mostlyBlack(frame)) {
                if (fallback != null) {
                    fallback.recycle();
                }
                return scale(frame);
            }
            if (fallback != null) {
                fallback.recycle();
            }
            fallback = frame;
        }
        return fallback == null ? null : scale(fallback);
    }

    private static boolean downloadPrefix(String url, File dest) {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "AhojToon/1.0");
            conn.setRequestProperty("Range", "bytes=0-" + (PREFIX_CAP - 1));
            int code = conn.getResponseCode();
            if (code >= 400) {
                return false;
            }
            in = conn.getInputStream();
            out = new FileOutputStream(dest);
            byte[] buf = new byte[16384];
            int total = 0;
            int n;
            while (total < PREFIX_CAP && (n = in.read(buf)) >= 0) {
                int take = Math.min(n, PREFIX_CAP - total);
                out.write(buf, 0, take);
                total += take;
            }
            out.flush();
            return total >= 4096;
        } catch (Exception e) {
            return false;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private void show(final Bitmap bmp, final String path) {
        if (!alive) {
            return;
        }
        activity.runOnUiThread(new Runnable() {
            public void run() {
                if (!alive || bmp.isRecycled()) {
                    return;
                }
                Target current;
                synchronized (targets) {
                    current = targets.get(path);
                }
                if (current == null || !path.equals(current.image.getTag())) {
                    return;
                }
                apply(current.image, current.placeholder, current.badge, bmp);
            }
        });
    }

    private void detach(ImageView image, String nextPath) {
        Object tag = image.getTag();
        if (!(tag instanceof String) || tag.equals(nextPath)) {
            return;
        }
        synchronized (targets) {
            Target prev = targets.get(tag);
            if (prev != null && prev.image == image) {
                targets.remove(tag);
            }
        }
    }

    private static void apply(ImageView image, View placeholder, View badge, Bitmap bmp) {
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImageBitmap(bmp);
        image.setVisibility(View.VISIBLE);
        if (placeholder != null) {
            placeholder.setVisibility(View.GONE);
        }
        if (badge != null) {
            badge.setVisibility(View.VISIBLE);
        }
    }

    private Bitmap readDisk(String path) {
        File file = fileFor(path);
        if (!file.exists() || file.length() < 32) {
            return null;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        opts.inDither = true;
        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        if (bmp == null) {
            file.delete();
        }
        return bmp;
    }

    private void writeDisk(String path, Bitmap bmp) {
        File dest = fileFor(path);
        File tmp = new File(dir, dest.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)) {
                return;
            }
            out.flush();
            out.close();
            out = null;
            if (dest.exists()) {
                dest.delete();
            }
            if (!tmp.renameTo(dest)) {
                tmp.delete();
            }
        } catch (Exception e) {
            if (tmp.exists()) {
                tmp.delete();
            }
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private File fileFor(String path) {
        return new File(dir, sha1(path) + ".jpg");
    }

    private static Bitmap decode(byte[] data) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth < 32 || bounds.outHeight < 32) {
            return null;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample(bounds.outWidth, bounds.outHeight, 480);
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        opts.inDither = true;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    private static int sample(int w, int h, int max) {
        int size = 1;
        while (w / size > max || h / size > max) {
            size *= 2;
        }
        return size;
    }

    private static Bitmap scale(Bitmap src) {
        int max = 480;
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= max && h <= max) {
            return src;
        }
        float factor = max / (float) Math.max(w, h);
        int nw = Math.max(1, Math.round(w * factor));
        int nh = Math.max(1, Math.round(h * factor));
        Bitmap out = Bitmap.createScaledBitmap(src, nw, nh, true);
        if (out != src) {
            src.recycle();
        }
        return out;
    }

    private static boolean mostlyBlack(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w < 2 || h < 2) {
            return true;
        }
        long sum = 0;
        int n = 0;
        int stepX = Math.max(1, w / 6);
        int stepY = Math.max(1, h / 6);
        for (int y = h / 10; y < h * 9 / 10; y += stepY) {
            for (int x = w / 10; x < w * 9 / 10; x += stepX) {
                int c = bmp.getPixel(x, y);
                int r = (c >> 16) & 0xff;
                int g = (c >> 8) & 0xff;
                int b = c & 0xff;
                sum += (r * 3 + g * 6 + b) / 10;
                n++;
            }
        }
        return n == 0 || sum / n < 18;
    }

    private static boolean isJpeg(byte[] data) {
        return data != null && data.length > 800
                && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8;
    }

    private static int crc(byte[] data) {
        CRC32 crc32 = new CRC32();
        crc32.update(data);
        return (int) crc32.getValue();
    }

    private static String sha1(String path) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] raw = digest.digest(path.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < raw.length; i++) {
                sb.append(String.format(Locale.US, "%02x", raw[i] & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(path.hashCode());
        }
    }

    private static final class Target {
        ImageView image;
        View placeholder;
        View badge;
    }

    private static String extOf(String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot >= path.length() - 1) {
            return "mp4";
        }
        String ext = path.substring(dot + 1).toLowerCase(Locale.US);
        if (ext.length() == 0 || ext.length() > 4) {
            return "mp4";
        }
        for (int i = 0; i < ext.length(); i++) {
            char c = ext.charAt(i);
            if ((c < 'a' || c > 'z') && (c < '0' || c > '9')) {
                return "mp4";
            }
        }
        return ext;
    }
}
