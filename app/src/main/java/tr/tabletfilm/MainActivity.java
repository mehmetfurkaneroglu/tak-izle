package tr.tabletfilm;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The tablet's videos as pictures, in sections by {@link Library}; with no tablet, how to connect. */
public final class MainActivity extends Activity {
    static final String TAG = "TabletFilm";
    static final String POSITIONS = "positions";
    static final int DIM = 0xFF9CA1A8;
    private static final int WHITE = 0xFFF4F4F2;
    private static final int COLUMNS = 4;
    private static final int GAP = 18;
    private static final int SIDE = 56;
    private static final String PERMISSION = "tr.tabletfilm.USB_PERMISSION";
    private static final Locale TR = new Locale("tr", "TR");
    private static final String CONNECT = "Telefonunu ya da tabletini kabloyla TV'ye tak, kilidini aç.\n"
            + "Cihazda izin sorusu çıkarsa \"İzin ver\"e bas.\n"
            + "Çıkmazsa bildirimlerden \"Dosya aktarımı\"nı seç.";

    /** What the player opens; set just before it starts. */
    static Library.Item playing;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pictures = Executors.newSingleThreadExecutor();
    private final List<Tablet.Video> videos = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    /** Pictures still to be taken, the ones on screen first. Shared with the thread that takes them. */
    private final List<Card> missing = new ArrayList<>();
    private int rowHeight;
    private UsbManager usb;
    private Typeface light;
    private Typeface regular;
    private Shelf scroll;
    private LinearLayout content;
    private LinearLayout help;
    private TextView helpStatus;
    private TextView status;
    private String line = "";
    private Thread worker;
    private Frames frames;
    private boolean resumed;
    private boolean asked;
    private boolean inPlayer;
    private boolean away;
    private long built;
    private int shown;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            UsbDevice d = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())) {
                if (!Tablet.isOpen(d)) return;   // another device, such as a USB stick
                stopWorker();
                stopFrames();
                Tablet.close();
                asked = false;
            }
            connect();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        usb = getSystemService(UsbManager.class);
        light = getResources().getFont(R.font.outfit_light);
        regular = getResources().getFont(R.font.outfit_regular);
        FrameLayout root = new FrameLayout(this);
        scroll = new Shelf(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> loadVisible());
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(SIDE), dp(34), dp(SIDE), dp(48));
        content.setClipChildren(false);
        content.setClipToPadding(false);
        scroll.addView(content);
        root.addView(scroll);

        help = new LinearLayout(this);
        help.setOrientation(LinearLayout.VERTICAL);
        help.setGravity(Gravity.CENTER_VERTICAL);
        help.setPadding(dp(SIDE), 0, dp(SIDE), 0);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.mark);
        LinearLayout.LayoutParams small = new LinearLayout.LayoutParams(dp(64), dp(64));
        small.setMargins(-dp(6), 0, 0, dp(10));
        help.addView(mark, small);
        TextView title = text(40, WHITE, light);
        title.setText(R.string.app_name);
        help.addView(title);
        helpStatus = text(18, WHITE, regular);
        helpStatus.setPadding(0, dp(10), 0, dp(26));
        help.addView(helpStatus);
        TextView steps = text(18, DIM, light);
        steps.setText(CONNECT);
        steps.setLineSpacing(dp(8), 1f);
        help.addView(steps);
        root.addView(help);
        setContentView(root);

        IntentFilter filter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        filter.addAction(PERMISSION);
        registerReceiver(receiver, filter);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        asked = false;
        away = true;   // opened from the home screen, perhaps from behind the player
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        for (Row r : rows) for (Card c : r.cards) c.showDetail();   // saved positions may have moved
        connect();
        if (away) refresh();
        away = false;
        startFrames();
    }

    /** Not when only the player was in front: then nothing was added. */
    @Override
    protected void onStop() {
        super.onStop();
        away = !inPlayer;
        inPlayer = false;
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        stopFrames();   // the cable is the player's now
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(receiver);
        main.removeCallbacksAndMessages(null);
        stopWorker();
        pictures.shutdownNow();
        if (isFinishing()) Tablet.close();
        super.onDestroy();
    }

    private void stopWorker() {
        if (worker != null) worker.interrupt();
        worker = null;
    }

    private void connect() {
        UsbDevice d = Tablet.find(usb);
        if (d == null) {
            stopWorker();
            clear();
            show("Bağlı telefon ya da tablet yok");
            return;
        }
        if (Tablet.isOpen(d) && (worker != null || !videos.isEmpty())) return;
        if (!usb.hasPermission(d)) {
            clear();
            show("TV'nin USB izni bekleniyor. Çıkan pencerede \"Tamam\"ı seç.");
            if (!asked) {
                asked = true;
                usb.requestPermission(d, PendingIntent.getBroadcast(this, 0,
                        new Intent(PERMISSION).setPackage(getPackageName()), 0));
            }
            return;
        }
        if (worker != null) return;
        clear();
        show("Cihaza bağlanılıyor…");
        Thread t = new Thread(() -> work(d), "tablet-scan");
        worker = t;
        t.start();
    }

    private void work(UsbDevice d) {
        try {
            Tablet.open(usb, d);
            while (!Tablet.hasStorage()) {
                post(() -> show("Cihaz bağlı ama dosyalarını göstermiyor. Kilidini aç ve \"İzin ver\"e bas."));
                Thread.sleep(2000);
            }
            post(() -> show("Videolar aranıyor…"));
            long start = System.currentTimeMillis();
            List<String> failed = new ArrayList<>();
            List<Tablet.Video> seen = new ArrayList<>();
            Tablet.scan(found -> {
                seen.addAll(found);
                post(() -> {
                    videos.addAll(found);
                    if (rows.isEmpty() || System.currentTimeMillis() - built > 2000) build();
                });
            }, failed);
            Map<String, Integer> counts = new TreeMap<>();
            for (Tablet.Video v : seen) counts.merge(v.file.folder, 1, Integer::sum);
            Log.i(TAG, "folders " + counts);
            Log.i(TAG, "scan took " + (System.currentTimeMillis() - start) + " ms, not listed: " + failed);
            post(() -> {
                worker = null;
                if (shown != videos.size()) build();
                showCount();
                startFrames();
            });
        } catch (InterruptedException e) {
            Log.i(TAG, "scan stopped");
        } catch (IOException e) {
            Log.w(TAG, "tablet", e);
            Tablet.close();
            post(() -> {
                worker = null;
                clear();
                show("Cihaz yanıt vermedi. Kabloyu çıkarıp tekrar tak.");
            });
        }
    }

    /** Looks for videos added or deleted while another app was in front; the list only changes if they were. */
    private void refresh() {
        if (worker != null || videos.isEmpty() || !Tablet.isOpen(Tablet.find(usb))) return;
        Thread t = new Thread(() -> {
            List<Tablet.Video> now = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            boolean whole = false;
            try {
                if (Tablet.hasStorage()) {   // not while the tablet is locked
                    Tablet.scan(now::addAll, failed);
                    whole = !Thread.interrupted();
                }
            } catch (IOException e) {
                Log.w(TAG, "refresh", e);   // the list on screen stays as it was
            }
            boolean good = whole;
            Log.i(TAG, "refresh: " + now.size() + (good ? "" : ", incomplete"));
            post(() -> {
                worker = null;
                // A folder that did not answer this time keeps what it had.
                for (Tablet.Video v : videos) {
                    for (String f : failed) {
                        if (v.file.folder.equals(f) || v.file.folder.startsWith(f + "/")) {
                            now.add(v);
                            break;
                        }
                    }
                }
                if (good && !handles(now).equals(handles(videos))) {
                    Log.i(TAG, "list changed: " + videos.size() + " to " + now.size());
                    videos.clear();
                    videos.addAll(now);
                    build();
                    showCount();
                }
                startFrames();
            });
        }, "tablet-refresh");
        worker = t;
        t.start();
    }

    private static Set<String> handles(List<Tablet.Video> list) {
        Set<String> all = new HashSet<>();
        for (Tablet.Video v : list) all.add(v.file.handle + v.file.key() + v.subtitles.size());
        return all;
    }

    private void showCount() {
        show(videos.isEmpty() ? "Cihazda video bulunamadı" : videos.size() + " video");
    }

    /** Runs on the main thread, unless this scan was stopped or replaced meanwhile. */
    private void post(Runnable r) {
        Thread from = Thread.currentThread();
        main.post(() -> {
            if (worker == from) r.run();
        });
    }

    private void clear() {
        videos.clear();
        rows.clear();
        shown = 0;
        synchronized (missing) {
            missing.clear();
        }
        content.removeAllViews();
        status = null;
    }

    private void show(String text) {
        line = text;
        boolean none = videos.isEmpty();
        help.setVisibility(none ? View.VISIBLE : View.GONE);
        scroll.setVisibility(none ? View.GONE : View.VISIBLE);
        helpStatus.setText(text);
        if (status != null) status.setText(text);
    }

    /** Up to four films side by side. Always as high as when filled, but filled only near the screen. */
    private static final class Row {
        final LinearLayout view;
        final View top;
        final List<Library.Item> items;
        final List<Card> cards = new ArrayList<>();

        Row(LinearLayout view, View top, List<Library.Item> items) {
            this.view = view;
            this.top = top;
            this.items = items;
        }
    }

    /** Lays out every section again, keeping the focus on the same film. */
    private void build() {
        built = System.currentTimeMillis();
        shown = videos.size();
        int focused = 0;
        for (Row r : rows) for (Card c : r.cards) if (c.isFocused()) focused = c.item.video.file.handle;
        rows.clear();
        content.removeAllViews();
        int targetRow = 0;
        int targetColumn = 0;
        for (Library.Section section : Library.arrange(videos)) {
            LinearLayout heading = new LinearLayout(this);
            TextView name = text(29, WHITE, light);
            name.setText(section.title);
            heading.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            boolean first = rows.isEmpty();
            if (first) {
                status = text(16, DIM, regular);
                heading.addView(status);
            }
            LinearLayout.LayoutParams top = new LinearLayout.LayoutParams(-1, -2);
            top.setMargins(0, first ? 0 : dp(22), 0, dp(12));
            content.addView(heading, top);
            for (int i = 0; i < section.items.size(); i += COLUMNS) {
                LinearLayout view = new LinearLayout(this);
                view.setClipChildren(false);
                Row row = new Row(view, i == 0 ? heading : view,
                        section.items.subList(i, Math.min(section.items.size(), i + COLUMNS)));
                for (int c = 0; c < row.items.size(); c++) {
                    if (row.items.get(c).video.file.handle == focused) {
                        targetRow = rows.size();
                        targetColumn = c;
                    }
                }
                rows.add(row);
                if (rowHeight == 0) {
                    fill(row);
                    row.cards.get(0).measure(View.MeasureSpec.makeMeasureSpec(cardWidth(), View.MeasureSpec.EXACTLY), 0);
                    rowHeight = row.cards.get(0).getMeasuredHeight();
                }
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, rowHeight);
                p.bottomMargin = dp(14);
                content.addView(view, p);
            }
        }
        show(line);
        if (rows.isEmpty()) return;
        fillAround(targetRow);
        rows.get(targetRow).cards.get(targetColumn).requestFocus();
        content.post(this::loadVisible);
    }

    private void fill(Row row) {
        if (!row.cards.isEmpty()) return;
        for (int i = 0; i < row.items.size(); i++) {
            Card card = new Card(row.items.get(i), row);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(cardWidth(), -2);
            if (i > 0) p.leftMargin = dp(GAP);
            row.view.addView(card, p);
            // Otherwise the end of a short row jumps to a neighbouring one.
            if (i == 0) card.setNextFocusLeftId(card.getId());
            if (i == row.items.size() - 1) card.setNextFocusRightId(card.getId());
            row.cards.add(card);
        }
    }

    /** The focus can only move to rows that are there, however fast the key repeats. */
    private void fillAround(int index) {
        for (int i = Math.max(0, index - 2); i <= Math.min(rows.size() - 1, index + 3); i++) fill(rows.get(i));
    }

    private int cardWidth() {
        return (getResources().getDisplayMetrics().widthPixels - 2 * dp(SIDE) - (COLUMNS - 1) * dp(GAP)) / COLUMNS;
    }

    /** Keeps cards and pictures only near the screen: a tablet can hold thousands of videos, the TV cannot. */
    private void loadVisible() {
        int screen = getResources().getDisplayMetrics().heightPixels;
        int at = scroll.getScrollY();
        List<Card> now = new ArrayList<>();
        List<Card> soon = new ArrayList<>();
        for (Row row : rows) {
            int y = row.view.getTop() - at;
            if (y > -screen && y < 2 * screen) {
                fill(row);
                for (Card c : row.cards) if (!c.load()) (y > -rowHeight && y < screen ? now : soon).add(c);
            } else if ((y < -2 * screen || y > 3 * screen) && !row.cards.isEmpty() && !row.view.hasFocus()) {
                row.view.removeAllViews();
                row.cards.clear();
            }
        }
        synchronized (missing) {
            missing.clear();
            missing.addAll(now);
            missing.addAll(soon);
        }
        startFrames();
    }

    private void startFrames() {
        if (!resumed || frames != null) return;
        synchronized (missing) {
            if (missing.isEmpty()) return;
        }
        Frames run = new Frames(this);
        frames = run;
        new Thread(() -> {
            boolean done = true;
            while (done && !run.isCancelled()) {
                Card card;
                synchronized (missing) {
                    if (missing.isEmpty()) break;
                    card = missing.remove(0);
                }
                done = run.take(card.item.video.file);
                boolean taken = done;
                main.post(() -> {
                    card.showDetail();
                    if (taken) card.taken = true;
                    card.load();
                });
            }
            boolean more = done;
            main.post(() -> {
                if (frames != run) return;
                frames = null;
                if (more) startFrames();   // scrolled on in the meantime
            });
        }, "tablet-frames").start();
    }

    private void stopFrames() {
        if (frames != null) frames.cancel();
        frames = null;
    }

    private void play(Card card) {
        playing = card.item;
        inPlayer = true;
        startActivity(new Intent(this, PlayerActivity.class));
    }

    private TextView text(int sp, int color, Typeface face) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        t.setIncludeFontPadding(false);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    static String time(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(TR, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(TR, "%d:%02d", s / 60, s % 60);
    }

    private static String length(long ms) {
        long minutes = Math.max(1, Math.round(ms / 60000.0));
        return minutes < 60 ? minutes + " dk" : minutes / 60 + " sa" + (minutes % 60 > 0 ? " " + minutes % 60 + " dk" : "");
    }

    private static String size(long bytes) {
        if (bytes == 0xFFFFFFFFL) return "4 GB+";
        return bytes >= 1L << 30 ? String.format(TR, "%.2f GB", bytes / (double) (1L << 30))
                : (bytes >> 20) + " MB";
    }

    /** Scrolls a whole row, or a section with its heading, to the same place instead of just into view. */
    private final class Shelf extends ScrollView {
        Shelf(Context context) {
            super(context);
        }

        @Override
        protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
            return 0;
        }

        void show(View top) {
            smoothScrollTo(0, Math.max(0, top.getTop() - dp(34)));
        }
    }

    /** One film: its picture, how far it was watched, and its name. */
    private final class Card extends LinearLayout {
        final Library.Item item;
        private final ImageView picture;
        private final TextView detail;
        private final Line watched;
        private boolean wanted;
        /** Its picture was tried; there may be none. */
        boolean taken;

        Card(Library.Item item, Row row) {
            super(MainActivity.this);
            this.item = item;
            setId(View.generateViewId());
            setOrientation(VERTICAL);
            setFocusable(true);
            setClipChildren(false);
            setClipToPadding(false);
            setDefaultFocusHighlightEnabled(false);

            FrameLayout ring = new FrameLayout(MainActivity.this);
            ring.setDuplicateParentStateEnabled(true);
            GradientDrawable outline = new GradientDrawable();
            outline.setStroke(dp(2), WHITE);
            outline.setCornerRadius(dp(11));
            StateListDrawable focus = new StateListDrawable();
            focus.addState(new int[] {android.R.attr.state_focused}, outline);
            ring.setBackground(focus);
            ring.setPadding(dp(5), dp(5), dp(5), dp(5));
            FrameLayout screen = new FrameLayout(MainActivity.this);
            screen.setBackgroundColor(0xFF1B1D21);
            screen.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline o) {
                    o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(7));
                }
            });
            screen.setClipToOutline(true);
            picture = new ImageView(MainActivity.this);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            screen.addView(picture, new FrameLayout.LayoutParams(-1, -1));
            watched = new Line(MainActivity.this);
            screen.addView(watched, new FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM));
            ring.addView(screen, new FrameLayout.LayoutParams(-1, -1));
            // The ring lies outside the column, so the pictures line up with the headings.
            LayoutParams p = new LayoutParams(cardWidth() + dp(10), cardWidth() * 9 / 16 + dp(10));
            p.setMargins(-dp(5), -dp(5), -dp(5), dp(3));
            addView(ring, p);

            TextView name = text(17, WHITE, regular);
            name.setText(item.title);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            addView(name);
            detail = text(14, DIM, regular);
            detail.setSingleLine(true);
            detail.setPadding(0, dp(3), 0, 0);
            addView(detail);
            showDetail();

            setOnClickListener(v -> play(this));
            setOnFocusChangeListener((v, on) -> {
                if (!on) return;
                fillAround(rows.indexOf(row));
                scroll.post(() -> scroll.show(row.top));
            });
        }

        void showDetail() {
            Tablet.Entry file = item.video.file;
            long at = getSharedPreferences(POSITIONS, MODE_PRIVATE).getLong(file.key(), 0);
            long length = Frames.length(MainActivity.this, file);
            detail.setText((at > 0 ? "Kaldığın yer " + time(at) : length > 0 ? length(length) : size(file.size))
                    + (item.video.subtitles.isEmpty() ? "" : "  ·  Altyazılı"));
            watched.set(at > 0 && length > 0 ? (float) at / length : 0, 0);
            setContentDescription(item.fullTitle + ", " + detail.getText());
        }

        /** False when the picture has yet to be taken from the film. */
        boolean load() {
            if (wanted) return true;
            File file = Frames.file(MainActivity.this, item.video.file);
            if (!taken && !file.exists()) return false;
            taken = true;
            wanted = true;
            pictures.execute(() -> {
                Bitmap b = Frames.load(file);
                main.post(() -> {
                    if (b == null) return;
                    picture.setImageBitmap(b);
                    picture.setAlpha(0f);
                    picture.animate().alpha(1f).setDuration(250);
                });
            });
            return true;
        }
    }
}
