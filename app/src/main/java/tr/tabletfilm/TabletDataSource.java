package tr.tabletfilm;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSpec;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Feeds the player straight from the tablet, a block at a time, so a film starts and seeks without being copied.
 * A few blocks are kept: MP4 and MKV readers hop between the index and the film.
 */
@UnstableApi
final class TabletDataSource extends BaseDataSource {
    private static final int BLOCK = 512 * 1024;
    private static final int KEEP = 8;

    /** The open film's blocks, shared by the data sources the player opens one after another. */
    static final class Blocks {
        private final long[] index = new long[KEEP];
        private final int[] handle = new int[KEEP];
        private final int[] length = new int[KEEP];
        private final long[] used = new long[KEEP];
        private final byte[][] data = new byte[KEEP][];
        private long clock;

        /** Copies from the block that holds {@code position}, never asking the tablet for bytes past {@code size}. */
        synchronized int read(int file, long size, long position, byte[] out, int offset, int count)
                throws IOException {
            long block = position / BLOCK;
            int slot = -1;
            int oldest = 0;
            for (int i = 0; i < KEEP; i++) {
                if (length[i] > 0 && handle[i] == file && index[i] == block) slot = i;
                if (used[i] < used[oldest]) oldest = i;
            }
            if (slot < 0) {
                slot = oldest;
                if (data[slot] == null) data[slot] = new byte[BLOCK];
                length[slot] = 0;   // stays empty if the read below fails
                long start = block * BLOCK;
                int want = (int) Math.min(BLOCK, size - start);
                int filled = Tablet.read(file, start, want, data[slot]);
                while (filled < want) {   // MTP may answer short
                    byte[] rest = new byte[want - filled];
                    int n = Tablet.read(file, start + filled, rest.length, rest);
                    if (n <= 0) throw new IOException("short read at " + (start + filled));
                    System.arraycopy(rest, 0, data[slot], filled, n);
                    filled += n;
                }
                handle[slot] = file;
                index[slot] = block;
                length[slot] = filled;
            }
            used[slot] = ++clock;
            int from = (int) (position - block * BLOCK);
            int n = Math.min(count, length[slot] - from);
            System.arraycopy(data[slot], from, out, offset, n);
            return n;
        }
    }

    private final Blocks blocks;
    private final Map<Integer, Tablet.Entry> files;
    /** Exact sizes by handle, once known. */
    private final Map<Integer, Long> sizes;
    private Uri uri;
    private int handle;
    private long size;
    private byte[] text;
    private long position;
    private long remaining;
    private boolean opened;

    TabletDataSource(Blocks blocks, Map<Integer, Tablet.Entry> files, Map<Integer, Long> sizes) {
        super(false);
        this.blocks = blocks;
        this.files = files;
        this.sizes = sizes;
    }

    static Uri uri(Tablet.Entry e, boolean subtitle) {
        return Uri.parse("tablet://" + (subtitle ? "sub" : "film") + "/" + (e.handle & 0xFFFFFFFFL));
    }

    @Override
    public long open(DataSpec spec) throws IOException {
        transferInitializing(spec);
        uri = spec.uri;
        handle = (int) Long.parseLong(uri.getLastPathSegment());
        Tablet.Entry file = files.get(handle);
        if (file == null) throw new IOException("unknown file");
        if ("sub".equals(uri.getHost())) {
            text = utf8(file);
            size = text.length;
        } else {
            Long known = sizes.get(handle);
            size = known != null ? known : Tablet.size(file);
            sizes.put(handle, size);
        }
        if (spec.position > size) {
            throw new DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE);
        }
        position = spec.position;
        remaining = size - position;
        if (spec.length != C.LENGTH_UNSET) remaining = Math.min(remaining, spec.length);
        opened = true;
        transferStarted(spec);
        return remaining;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (remaining == 0) return C.RESULT_END_OF_INPUT;
        int want = (int) Math.min(length, remaining);
        int n;
        if (text != null) {
            System.arraycopy(text, (int) position, buffer, offset, want);
            n = want;
        } else {
            n = blocks.read(handle, size, position, buffer, offset, want);
            if (n <= 0) throw new IOException("file ended early at " + position);
        }
        position += n;
        remaining -= n;
        bytesTransferred(n);
        return n;
    }

    @Override
    public Uri getUri() {
        return uri;
    }

    @Override
    public void close() {
        uri = null;
        text = null;
        if (opened) {
            opened = false;
            transferEnded();
        }
    }

    /** Older Turkish subtitles are Windows-1254, which the player would show with broken ş, ğ and ı. */
    private static byte[] utf8(Tablet.Entry file) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] part = new byte[64 * 1024];
        while (all.size() < file.size && all.size() < 8 * 1024 * 1024) {
            int n = Tablet.read(file.handle, all.size(),
                    (int) Math.min(part.length, file.size - all.size()), part);
            if (n <= 0) break;
            all.write(part, 0, n);
        }
        byte[] raw = all.toByteArray();
        if (raw.length > 1 && ((raw[0] == (byte) 0xFF && raw[1] == (byte) 0xFE)
                || (raw[0] == (byte) 0xFE && raw[1] == (byte) 0xFF))) return raw;   // UTF-16, known by its mark
        try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw));
            return raw;
        } catch (CharacterCodingException e) {
            return new String(raw, Charset.forName("windows-1254")).getBytes(StandardCharsets.UTF_8);
        }
    }
}
