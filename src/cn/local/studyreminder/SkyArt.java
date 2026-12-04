package cn.local.studyreminder;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class SkyArt {
    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<Long, Bitmap> CACHE = new LruCache<Long, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(Long key, Bitmap value) { return value.getByteCount(); }
    };

    private SkyArt() {}

    static void load(Resources resources, int id, int width, int height, Consumer<Bitmap> callback) {
        if (id == 0 || width < 1 || height < 1) return;
        DECODER.execute(() -> {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeResource(resources, id, options);
            int sample = 1;
            while (options.outWidth / (sample * 2) >= width && options.outHeight / (sample * 2) >= height) {
                sample *= 2;
            }
            long key = ((long) id << 32) | sample;
            Bitmap bitmap = CACHE.get(key);
            if (bitmap == null) {
                options.inJustDecodeBounds = false;
                options.inSampleSize = sample;
                bitmap = BitmapFactory.decodeResource(resources, id, options);
                if (bitmap != null) CACHE.put(key, bitmap);
            }
            Bitmap ready = bitmap;
            MAIN.post(() -> callback.accept(ready));
        });
    }
}
