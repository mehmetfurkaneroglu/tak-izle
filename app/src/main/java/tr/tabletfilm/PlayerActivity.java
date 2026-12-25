package tr.tabletfilm;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Plays one film from the tablet: OK pauses, Left and Right seek, Up opens sound and subtitles, Back leaves. */
@UnstableApi
public final class PlayerActivity extends Activity {
    private static final long HIDE_MS = 4000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Library.Item item;
    private Tablet.Video video;
    private ExoPlayer player;
    private FrameLayout root;
    private SurfaceView surface;
    private Pictures pictures;
    private TextView subtitle;
    private LinearLayout controls;
    private TextView clock;
    private TextView state;
    private Line bar;
    private ProgressBar busy;
    private TextView message;
    private long target = C.TIME_UNSET;
    private boolean warned;

    private final Runnable hide = () -> {
        if (player != null && player.isPlaying()) controls.setVisibility(View.GONE);
    };
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            update();
            main.postDelayed(this, 500);
        }
    };
    /** Seeking waits for the key to rest, so holding it down does not send the tablet a request per step. */
    private final Runnable seek = () -> {
        if (player != null && target != C.TIME_UNSET) player.seekTo(target);
        target = C.TIME_UNSET;
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        item = MainActivity.playing;
        if (item == null) {   // the process was restarted: back to the list
            finish();
            return;
        }
        video = item.video;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        surface = new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        pictures = new Pictures(this);
        root.addView(pictures, new FrameLayout.LayoutParams(-1, -1));
        subtitle = text(27, Color.WHITE);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setShadowLayer(dp(3), 0, 0, Color.BLACK);
        FrameLayout.LayoutParams low = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        low.setMargins(dp(60), 0, dp(60), dp(36));
        busy = new ProgressBar(this);
        root.addView(busy, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
        message = text(21, Color.WHITE);
        message.setGravity(Gravity.CENTER);
        message.setVisibility(View.GONE);
        root.addView(message, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        root.addView(controls(), new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(subtitle, low);
        // While the controls are up, the subtitle stands above them.
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> subtitle.setTranslationY(
                controls.getVisibility() == View.VISIBLE ? low.bottomMargin - dp(8)
                        - (controls.getHeight() - controls.getPaddingTop()) : 0));
        setContentView(root);
    }

    private View controls() {
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(56), dp(90), dp(56), dp(38));
        controls.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[] {0xD9000000, 0x99000000, 0}));
        TextView title = text(27, Color.WHITE);
        title.setTypeface(getResources().getFont(R.font.outfit_light));
        title.setText(item.fullTitle);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        controls.addView(title);
        bar = new Line(this);
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(-1, dp(2));
        wide.setMargins(0, dp(14), 0, dp(10));
        controls.addView(bar, wide);
        LinearLayout line = new LinearLayout(this);
        clock = text(16, Color.WHITE);
        line.addView(clock);
        state = text(16, 0xFFC4C8CE);
        state.setGravity(Gravity.END);
        line.addView(state, new LinearLayout.LayoutParams(0, -2, 1f));
        controls.addView(line);
        return controls;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (video == null) return;
        Map<Integer, Tablet.Entry> files = new ConcurrentHashMap<>();
        files.put(video.file.handle, video.file);
        List<MediaItem.SubtitleConfiguration> subtitles = new ArrayList<>();
        for (Tablet.Entry s : video.subtitles) {
            files.put(s.handle, s);
            String ext = Tablet.extension(s.name);
            subtitles.add(new MediaItem.SubtitleConfiguration.Builder(TabletDataSource.uri(s, true))
                    .setMimeType(ext.equals("srt") ? MimeTypes.APPLICATION_SUBRIP
                            : ext.equals("vtt") ? MimeTypes.TEXT_VTT : MimeTypes.TEXT_SSA)
                    .setLabel(s.name)
                    .setSelectionFlags(subtitles.isEmpty() ? C.SELECTION_FLAG_DEFAULT : 0)
                    .build());
        }
        TabletDataSource.Blocks blocks = new TabletDataSource.Blocks();
        Map<Integer, Long> sizes = new ConcurrentHashMap<>();
        // The TV has under 1 GB of memory: hold 24 MB of film at most.
        player = new ExoPlayer.Builder(this, new DefaultRenderersFactory(this).setEnableDecoderFallback(true))
                .setMediaSourceFactory(new DefaultMediaSourceFactory(
                        () -> new TabletDataSource(blocks, files, sizes)))
                .setLoadControl(new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(10_000, 40_000, 1_000, 2_000)
                        .setTargetBufferBytes(24 * 1024 * 1024)
                        .setPrioritizeTimeOverSizeThresholds(false)
                        .build())
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                .build();
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguage("tr").setPreferredTextLanguage("tr").build());
        player.setVideoSurfaceView(surface);
        player.addListener(new Events());
        player.setMediaItem(new MediaItem.Builder().setUri(TabletDataSource.uri(video.file, false))
                .setSubtitleConfigurations(subtitles).build(), positions().getLong(video.file.key(), 0));
        player.setPlayWhenReady(true);
        player.prepare();
        showControls();
        main.post(tick);
    }

    /** Here and not in onStop, which runs after the list is back on screen and has read the positions. */
    @Override
    protected void onPause() {
        super.onPause();
        if (player != null) savePosition();
    }

    @Override
    protected void onStop() {
        super.onStop();
        main.removeCallbacksAndMessages(null);
        if (player == null) return;
        savePosition();
        player.release();
        player = null;
        target = C.TIME_UNSET;
    }

    private SharedPreferences positions() {
        return getSharedPreferences(MainActivity.POSITIONS, MODE_PRIVATE);
    }

    private void savePosition() {
        long at = target != C.TIME_UNSET ? target : player.getCurrentPosition();
        long length = player.getDuration();
        if (length == C.TIME_UNSET) return;   // never got going: keep what was saved
        Frames.saveLength(this, video.file, length);
        SharedPreferences.Editor edit = positions().edit();
        // Barely started, or into the closing credits: next time from the beginning.
        if (at < 30_000 || at > length * 95 / 100) edit.remove(video.file.key());
        else edit.putLong(video.file.key(), at);
        edit.apply();
    }

    private final class Events implements Player.Listener {
        @Override
        public void onPlaybackStateChanged(int now) {
            busy.setVisibility(now == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
            if (now == Player.STATE_ENDED) finish();
        }

        @Override
        public void onIsPlayingChanged(boolean playing) {
            showControls();
        }

        @Override
        public void onVideoSizeChanged(VideoSize size) {
            if (size.width == 0 || size.height == 0) return;
            float film = size.width * size.pixelWidthHeightRatio / size.height;
            int w = root.getWidth();
            int h = root.getHeight();
            if (film > (float) w / h) h = Math.round(w / film);
            else w = Math.round(h * film);
            surface.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
            Log.i(MainActivity.TAG, "video " + size.width + "x" + size.height);
        }

        @Override
        public void onTracksChanged(Tracks tracks) {
            if (warned || tracks.isEmpty()) return;
            if (tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) {
                warned = true;
                notice("TV bu filmin ses biçimini çözemiyor, sessiz oynuyor.");
            }
        }

        @Override
        public void onCues(CueGroup group) {
            SpannableStringBuilder lines = new SpannableStringBuilder();
            List<Cue> images = new ArrayList<>();
            for (Cue c : group.cues) {
                if (c.bitmap != null) images.add(c);
                else if (c.text != null) {
                    if (lines.length() > 0) lines.append("\n");
                    lines.append(c.text);
                }
            }
            subtitle.setText(lines);
            pictures.show(images);
        }

        @Override
        public void onPlayerError(PlaybackException e) {
            Log.w(MainActivity.TAG, "playback " + e.getErrorCodeName(), e);
            savePosition();
            busy.setVisibility(View.GONE);
            boolean usb = e.errorCode >= 2000 && e.errorCode < 3000;
            message.setText(usb ? "Bağlantı kesildi.\nKabloyu kontrol et, Geri tuşuyla listeye dön."
                    : "TV bu filmi oynatamadı.\nBiçimi desteklenmiyor olabilir. Geri tuşuyla listeye dön.");
            message.setVisibility(View.VISIBLE);
        }
    }

    private void notice(String line) {
        message.setText(line);
        message.setVisibility(View.VISIBLE);
        main.postDelayed(() -> message.setVisibility(View.GONE), 6000);
    }

    @Override
    public boolean onKeyDown(int key, KeyEvent event) {
        if (player == null) return super.onKeyDown(key, event);
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (event.getRepeatCount() == 0) player.setPlayWhenReady(!player.getPlayWhenReady());
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                player.play();
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                player.pause();
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                step(-1, event.getRepeatCount());
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                step(1, event.getRepeatCount());
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_MENU:
                if (event.getRepeatCount() == 0) options();
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                finish();
                return true;
            default:
                return super.onKeyDown(key, event);
        }
        showControls();
        return true;
    }

    /** 10 seconds a press; held down, a minute at a time. */
    private void step(int direction, int repeat) {
        long length = player.getDuration();
        if (length == C.TIME_UNSET) return;
        long from = target != C.TIME_UNSET ? target : player.getCurrentPosition();
        long by = repeat > 5 ? 60_000 : 10_000;
        target = Math.max(0, Math.min(length - 1000, from + direction * by));
        main.removeCallbacks(seek);
        main.postDelayed(seek, 350);
    }

    private void showControls() {
        controls.setVisibility(View.VISIBLE);
        update();
        main.removeCallbacks(hide);
        main.postDelayed(hide, HIDE_MS);
    }

    private void update() {
        if (player == null) return;
        long length = player.getDuration();
        long at = target != C.TIME_UNSET ? target : player.getCurrentPosition();
        bar.set(length > 0 ? (float) at / length : 0, 0x4DFFFFFF);
        clock.setText(length > 0 ? MainActivity.time(at) : "");
        // The keys are only worth naming while there is time to read them.
        state.setText(player.getPlayWhenReady() ? length > 0 ? MainActivity.time(length) : ""
                : "Duraklatıldı  ·  ▲ Ses ve altyazı");
    }

    /** Every sound track, then the subtitles with an off switch. */
    private void options() {
        List<String> names = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        int sound = 0;
        int text = 0;
        boolean subtitlesOn = false;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            boolean audio = g.getType() == C.TRACK_TYPE_AUDIO;
            if (!audio && g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                int number = audio ? ++sound : ++text;
                boolean on = g.isTrackSelected(i);
                if (!audio) subtitlesOn |= on;
                int track = i;
                names.add((on ? "✓  " : "     ") + (audio ? "Ses: " : "Altyazı: ")
                        + describe(g.getTrackFormat(i), number));
                actions.add(() -> player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(g.getType(), false)
                        .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), track)).build()));
            }
        }
        if (text > 0) {
            names.add((subtitlesOn ? "     " : "✓  ") + "Altyazı: Kapalı");
            actions.add(() -> player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()));
        }
        if (names.isEmpty()) {
            notice("Bu filmde seçilecek ses ya da altyazı yok.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Ses ve altyazı")
                .setItems(names.toArray(new String[0]), (dialog, which) -> {
                    if (player != null) actions.get(which).run();
                }).show();
    }

    private static String describe(Format f, int number) {
        String language = f.language == null || f.language.equals("und") ? ""
                : new Locale(f.language).getDisplayLanguage(new Locale("tr"));
        String label = f.label == null ? "" : f.label;
        if (language.isEmpty() && label.isEmpty()) return String.valueOf(number);
        return language.isEmpty() ? label : label.isEmpty() ? language : language + " (" + label + ")";
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(getResources().getFont(R.font.outfit_regular));
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Picture subtitles (PGS, from Blu-ray copies), which carry their own place on the screen. */
    private static final class Pictures extends View {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF place = new RectF();
        private List<Cue> cues = Collections.emptyList();

        Pictures(Context context) {
            super(context);
        }

        void show(List<Cue> next) {
            if (cues.isEmpty() && next.isEmpty()) return;
            cues = next;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            for (Cue c : cues) {
                Bitmap b = c.bitmap;
                if (b == null) continue;
                float w = c.size != Cue.DIMEN_UNSET ? c.size * getWidth() : b.getWidth();
                float h = c.bitmapHeight != Cue.DIMEN_UNSET ? c.bitmapHeight * getHeight() : w * b.getHeight() / b.getWidth();
                float x = c.position != Cue.DIMEN_UNSET ? c.position * getWidth() : (getWidth() - w) / 2;
                float y = c.line != Cue.DIMEN_UNSET ? c.line * getHeight() : getHeight() * 0.95f - h;
                if (c.positionAnchor == Cue.ANCHOR_TYPE_MIDDLE) x -= w / 2;
                else if (c.positionAnchor == Cue.ANCHOR_TYPE_END) x -= w;
                if (c.lineAnchor == Cue.ANCHOR_TYPE_MIDDLE) y -= h / 2;
                else if (c.lineAnchor == Cue.ANCHOR_TYPE_END) y -= h;
                place.set(x, y, x + w, y + h);
                canvas.drawBitmap(b, null, place, paint);
            }
        }
    }
}
