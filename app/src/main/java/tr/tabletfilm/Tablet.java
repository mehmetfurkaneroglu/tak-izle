package tr.tabletfilm;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.mtp.MtpConstants;
import android.mtp.MtpDevice;
import android.mtp.MtpObjectInfo;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The tablet on the USB cable, read over MTP ("File transfer" on the tablet). Read-only: nothing here writes to or
 * deletes from it. Shared by the list and the player; everything but {@link #find} and {@link #isOpen} blocks, so
 * call it off the main thread.
 */
final class Tablet {
    private static final int ROOT = 0xFFFFFFFF;
    /** An MTP size field is 32 bits; this value means "4 GB or more, ask another way". */
    private static final long SIZE_UNKNOWN = 0xFFFFFFFFL;
    private static final Set<String> VIDEO = new HashSet<>(Arrays.asList(
            "mp4", "m4v", "mkv", "webm", "avi", "mov", "ts", "m2ts", "mts", "mpg", "mpeg", "3gp", "flv"));
    private static final Set<String> SUBTITLE = new HashSet<>(Arrays.asList("srt", "vtt", "ass", "ssa"));

    static final class Entry {
        final int handle;
        final String name;
        final String folder;
        final long size;

        Entry(int handle, String name, String folder, long size) {
            this.handle = handle;
            this.name = name;
            this.folder = folder;
            this.size = size;
        }

        String base() {
            int dot = name.lastIndexOf('.');
            return dot > 0 ? name.substring(0, dot) : name;
        }

        /** Handles change between connections, so the saved position goes by where the file is. */
        String key() {
            return folder + "/" + name + ":" + size;
        }
    }

    static final class Video {
        final Entry file;
        final List<Entry> subtitles = new ArrayList<>();

        Video(Entry file) {
            this.file = file;
        }
    }

    interface ScanListener {
        /** Called on the scanning thread, after each folder that has videos. */
        void found(List<Video> videos);
    }

    private static MtpDevice device;
    private static String deviceName;

    private Tablet() {
    }

    /** The first plugged-in device that offers MTP, or null. */
    static UsbDevice find(UsbManager usb) {
        for (UsbDevice d : usb.getDeviceList().values()) {
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                UsbInterface f = d.getInterface(i);
                if (f.getInterfaceClass() == 6 && f.getInterfaceSubclass() == 1 && f.getInterfaceProtocol() == 1) {
                    return d;
                }
            }
        }
        return null;
    }

    static synchronized boolean isOpen(UsbDevice d) {
        return device != null && d != null && d.getDeviceName().equals(deviceName);
    }

    static synchronized void open(UsbManager usb, UsbDevice d) throws IOException {
        if (isOpen(d)) return;
        close();
        UsbDeviceConnection connection = usb.openDevice(d);
        if (connection == null) throw new IOException("USB open refused");
        MtpDevice mtp = new MtpDevice(d);
        if (!mtp.open(connection)) {
            connection.close();
            throw new IOException("MTP open refused");
        }
        device = mtp;
        deviceName = d.getDeviceName();
    }

    static synchronized void close() {
        if (device != null) device.close();
        device = null;
        deviceName = null;
    }

    private static synchronized MtpDevice device() throws IOException {
        if (device == null) throw new IOException("no tablet");
        return device;
    }

    /** False while the tablet is locked or its "Allow access" question is unanswered: it then lists no storage. */
    static boolean hasStorage() throws IOException {
        int[] ids = device().getStorageIds();
        return ids != null && ids.length > 0;
    }

    /**
     * Walks every folder but the apps' and WhatsApp's: the likely film folders first, the camera's last. Folders the
     * tablet would not list are named in {@code failed}.
     */
    static void scan(ScanListener listener, List<String> failed) throws IOException {
        MtpDevice mtp = device();
        int[] storages = mtp.getStorageIds();
        if (storages == null) throw new IOException("storage list failed");
        for (int storage : storages) {
            ArrayDeque<Object[]> todo = new ArrayDeque<>();   // {handle, path}
            todo.add(new Object[] {ROOT, ""});
            List<Object[]> last = new ArrayList<>();   // the camera, after the films
            while (!todo.isEmpty()) {
                if (Thread.interrupted()) return;
                if (device() != mtp) throw new IOException("tablet changed");
                Object[] next = todo.poll();
                String path = (String) next[1];
                int[] handles = mtp.getObjectHandles(storage, 0, (Integer) next[0]);
                if (handles == null) handles = mtp.getObjectHandles(storage, 0, (Integer) next[0]);   // big folders
                if (handles == null) {
                    failed.add(path);
                    handles = new int[0];
                }
                List<Video> videos = new ArrayList<>();
                List<Entry> subtitles = new ArrayList<>();
                for (int handle : handles) {
                    MtpObjectInfo info = mtp.getObjectInfo(handle);
                    if (info == null || info.getName() == null) continue;
                    String name = info.getName();
                    if (info.getFormat() == MtpConstants.FORMAT_ASSOCIATION) {
                        if (name.startsWith(".")) continue;
                        // Apps' own files, and thousands of WhatsApp clips: not what the TV is for.
                        if (path.isEmpty() && name.equals("Android")) continue;
                        if (name.toLowerCase(Locale.ROOT).startsWith("whatsapp")) continue;
                        Object[] child = {handle, path.isEmpty() ? name : path + "/" + name};
                        if (path.isEmpty() && name.equals("DCIM")) last.add(child);
                        else if (path.isEmpty() && (name.equals("Movies") || name.startsWith("Download"))) todo.addFirst(child);
                        else todo.addLast(child);
                        continue;
                    }
                    if (name.startsWith(".")) continue;
                    String ext = extension(name);
                    Entry e = new Entry(handle, name, path, info.getCompressedSizeLong());
                    if (VIDEO.contains(ext)) videos.add(new Video(e));
                    else if (SUBTITLE.contains(ext)) subtitles.add(e);
                }
                if (todo.isEmpty() && !last.isEmpty()) {
                    todo.addAll(last);
                    last.clear();
                }
                if (videos.isEmpty()) continue;
                for (Video v : videos) {
                    String base = v.file.base().toLowerCase(Locale.ROOT);
                    for (Entry s : subtitles) {
                        // film.srt, film.tr.srt; or the only subtitle beside the only film.
                        if (s.name.toLowerCase(Locale.ROOT).startsWith(base + ".")
                                || (videos.size() == 1 && subtitles.size() == 1)) v.subtitles.add(s);
                    }
                }
                listener.found(videos);
            }
        }
    }

    static String extension(String name) {
        return name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    /** Bytes read into {@code buffer} from {@code offset}; 0 at the end of the file. */
    static int read(int handle, long offset, int length, byte[] buffer) throws IOException {
        long n = device().getPartialObject64(handle, offset, length, buffer);
        if (n < 0) throw new IOException("USB read failed at " + offset);
        return (int) n;
    }

    /**
     * The exact size. The listing gives it below 4 GB; above that the film's own header says where it ends. Reading
     * past the end to find out is not an option: some tablets drop the connection.
     */
    static long size(Entry e) throws IOException {
        if (e.size != SIZE_UNKNOWN) return e.size;
        String ext = extension(e.name);
        if (ext.equals("mkv") || ext.equals("webm")) return matroskaEnd(e.handle);
        if (ext.equals("mp4") || ext.equals("m4v") || ext.equals("mov")) return mp4End(e.handle);
        throw new IOException("4 GB+ file of unknown size");
    }

    /** The end of the last box needed for playback: walks box to box until both the index and the film are seen. */
    private static long mp4End(int handle) throws IOException {
        byte[] b = new byte[16];
        long at = 0;
        boolean moov = false;
        boolean mdat = false;
        while (!(moov && mdat)) {
            if (read(handle, at, 16, b) < 16) throw new IOException("bad MP4");
            long length = number(b, 0, 4);
            String type = new String(b, 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (length == 1) length = number(b, 8, 8);
            if (length < 8) throw new IOException("bad MP4 box");
            moov |= type.equals("moov");
            mdat |= type.equals("mdat");
            at += length;
        }
        return at;
    }

    /** EBML header, then the Segment element, whose length covers the rest of the file. */
    private static long matroskaEnd(int handle) throws IOException {
        byte[] b = new byte[4096];
        int n = read(handle, 0, b.length, b);
        if (n < 64 || number(b, 0, 4) != 0x1A45DFA3L) throw new IOException("bad MKV");
        int width = Integer.numberOfLeadingZeros(b[4] & 0xFF) - 23;
        int at = 4 + width + (int) (number(b, 4, width) & ((1L << (7 * width)) - 1));
        if (at + 12 > n || number(b, at, 4) != 0x18538067L) throw new IOException("bad MKV segment");
        at += 4;
        width = Integer.numberOfLeadingZeros(b[at] & 0xFF) - 23;
        long mask = (1L << (7 * width)) - 1;
        long length = number(b, at, width) & mask;
        if (length == mask) throw new IOException("MKV without a length");
        return at + width + length;
    }

    private static long number(byte[] b, int at, int bytes) {
        long v = 0;
        for (int i = 0; i < bytes; i++) v = v << 8 | b[at + i] & 0xFF;
        return v;
    }
}
