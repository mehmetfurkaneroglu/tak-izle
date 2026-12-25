package tr.tabletfilm;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;
import android.util.Log;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * A still from each film, taken once over the cable and kept on the TV. One film at a time on a thread of its own;
 * {@link #cancel} makes the film being read end at once, so playback never waits for it.
 */
@OptIn(markerClass = UnstableApi.class)
final class Frames {
    static final int WIDTH = 432;
    static final int HEIGHT = 243;
    private static final String LENGTHS = "lengths";
    /** Where to look, as parts of the film: past the logos, early enough to give nothing away. */
    private static final float[] PLACES = {0.12f, 0.2f, 0.3f, 0.06f};

    private final Context context;
    private final TabletDataSource.Blocks blocks = new TabletDataSource.Blocks();
    private volatile boolean cancelled;

    Frames(Context context) {
        this.context = context.getApplicationContext();
    }

    void cancel() {
        cancelled = true;
    }

    boolean isCancelled() {
        return cancelled;
    }

    static File file(Context context, Tablet.Entry e) {
        return new File(new File(context.getCacheDir(), "frames"),
                Integer.toHexString(e.key().hashCode()) + "-" + Long.toHexString(e.size) + ".jpg");
    }

    /** In milliseconds; 0 until the film has been read once. */
    static long length(Context context, Tablet.Entry e) {
        return lengths(context).getLong(e.key(), 0);
    }

    static void saveLength(Context context, Tablet.Entry e, long ms) {
        lengths(context).edit().putLong(e.key(), ms).apply();
    }

    private static SharedPreferences lengths(Context context) {
        return context.getSharedPreferences(LENGTHS, Context.MODE_PRIVATE);
    }

    static Bitmap load(File file) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(file.getPath(), o);
    }

    /** False when cancelled or the tablet went away: worth another try later. An empty file marks a film without. */
    boolean take(Tablet.Entry e) {
        File out = file(context, e);
        if (out.exists()) return true;
        long start = System.currentTimeMillis();
        MediaMetadataRetriever film = new MediaMetadataRetriever();
        Bitmap best = null;
        Source source = null;
        try {
            source = new Source(e, Tablet.size(e));
            film.setDataSource(source);
            String text = film.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long length = text == null ? 0 : Long.parseLong(text);
            if (length > 0) saveLength(context, e, length);
            double most = -1;
            for (float place : PLACES) {
                if (cancelled) return false;
                Bitmap b = film.getScaledFrameAtTime((long) (length * 1000 * place),
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720);
                if (b == null) continue;
                double detail = detail(b);
                if (detail > most) {
                    most = detail;
                    best = b;
                }
                if (detail > 30) break;   // neither a black screen nor a title card
            }
        } catch (IOException | RuntimeException ex) {
            Log.w(MainActivity.TAG, "no frame: " + ex);
        } finally {
            try {
                film.release();
            } catch (IOException | RuntimeException ex) {
                Log.w(MainActivity.TAG, "release: " + ex);
            }
        }
        if (cancelled || (best == null && (source == null || source.failed))) return false;
        File folder = out.getParentFile();
        File part = new File(folder, "part");
        folder.mkdirs();
        try (FileOutputStream stream = new FileOutputStream(part)) {
            if (best != null) crop(best).compress(Bitmap.CompressFormat.JPEG, 85, stream);
        } catch (IOException ex) {
            Log.w(MainActivity.TAG, "frame not saved: " + ex);
            return true;   // a full disk: do not keep trying
        }
        Log.i(MainActivity.TAG, "frame " + (best == null ? "none" : best.getWidth() + "x" + best.getHeight())
                + " in " + (System.currentTimeMillis() - start) + " ms");
        return part.renameTo(out);
    }

    /** Cuts off black bars that are part of the film, then fits what is left to the card. */
    private static Bitmap crop(Bitmap b) {
        int w = b.getWidth();
        int h = b.getHeight();
        int bar = 0;
        while (bar < h / 5 && dark(b, bar) && dark(b, h - 1 - bar)) bar++;
        if (bar > 0) bar += 2;   // the blurred edge
        int height = h - 2 * bar;
        int width = Math.min(w, height * WIDTH / HEIGHT);
        height = Math.min(height, width * HEIGHT / WIDTH);
        Bitmap cut = Bitmap.createBitmap(b, (w - width) / 2, (h - height) / 2, width, height);
        return Bitmap.createScaledBitmap(cut, WIDTH, HEIGHT, true);
    }

    /** Nearly all of the row is black; a channel's logo may sit in the bar. */
    private static boolean dark(Bitmap b, int y) {
        int lit = 0;
        for (int x = 0; x < b.getWidth(); x += 4) {
            int c = b.getPixel(x, y);
            if ((c >> 16 & 0xFF) + (c >> 8 & 0xFF) + (c & 0xFF) > 60) lit++;
        }
        return lit * 4 < b.getWidth() / 6;
    }

    /** How much the brightness varies, from 0 for a flat picture; dark scenes score low as well. */
    private static double detail(Bitmap b) {
        double sum = 0;
        double squares = 0;
        int n = 0;
        for (int y = b.getHeight() / 8; y < b.getHeight() * 7 / 8; y += 6) {
            for (int x = 0; x < b.getWidth(); x += 6) {
                int c = b.getPixel(x, y);
                double light = 0.3 * (c >> 16 & 0xFF) + 0.59 * (c >> 8 & 0xFF) + 0.11 * (c & 0xFF);
                sum += light;
                squares += light * light;
                n++;
            }
        }
        double mean = sum / n;
        return Math.sqrt(Math.max(0, squares / n - mean * mean)) * Math.min(1, mean / 60);
    }

    private final class Source extends MediaDataSource {
        private final Tablet.Entry file;
        private final long size;
        volatile boolean failed;

        Source(Tablet.Entry file, long size) {
            this.file = file;
            this.size = size;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
            if (cancelled) throw new IOException("cancelled");
            if (position >= size) return -1;
            if (length == 0) return 0;
            try {
                int done = 0;
                int want = (int) Math.min(length, size - position);
                while (done < want) {
                    done += blocks.read(file.handle, size, position + done, buffer, offset + done, want - done);
                }
                return done;
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }

        @Override
        public long getSize() {
            return size;
        }

        @Override
        public void close() {
        }
    }
}
