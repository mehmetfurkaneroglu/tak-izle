package tr.tabletfilm;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns file names into titles and sorts the videos into sections, by general rules only:
 * two or more names that differ in a number are a series; a folder with a name of its own is a section; the rest,
 * loose files and downloaders' folders, is "İndirilenler". The tablet's own recordings come last.
 */
final class Library {
    static final class Item {
        final Tablet.Video video;
        /** Under the picture. */
        final String title;
        /** In the player, where the section's heading is not on screen. */
        final String fullTitle;

        Item(Tablet.Video video, String title, String fullTitle) {
            this.video = video;
            this.title = title;
            this.fullTitle = fullTitle;
        }
    }

    static final class Section {
        final String title;
        final List<Item> items = new ArrayList<>();
        /** 0 downloads, 1 series and folders, 2 the tablet's own recordings. */
        final int rank;

        Section(String title, int rank) {
            this.title = title;
            this.rank = rank;
        }
    }

    /** What one file's name and folder say about it. */
    private static final class Entry {
        final Tablet.Video video;
        String folder;       // heading, null for downloads
        boolean device;      // recorded by the tablet
        String title;
        String date;         // sortable, for names that are only a date
        String series;       // null when the name has no number
        boolean episode;     // the number is said to be an episode, not just part of a name
        int season;
        int number;
        long id;

        Entry(Tablet.Video video) {
            this.video = video;
        }
    }

    private static final String DOWNLOADS = "İndirilenler";
    private static final Locale TR = new Locale("tr", "TR");
    private static final int ANY = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    /** Folders that only say "videos are here". */
    private static final Set<String> PLAIN = new HashSet<>(Arrays.asList("", "download", "downloads", "movies",
            "movie", "video", "videos", "film", "films", "filmler", "indirilenler", "dcim", "media", "documents"));
    /** A downloader's own number at the end: name_8768. */
    private static final Pattern ID = Pattern.compile("^(.*\\D.*?)_(\\d{4,9})$");
    private static final Pattern YEAR = Pattern.compile("(19|20)\\d\\d");
    private static final Pattern QUALITY = Pattern.compile("[ \\[(-]+(?:2160p|1080p|1080i|720p|576p|480p|4K|UHD|WEB|WEB-?DL"
            + "|WEB-?Rip|BluRay|BDRip|BRRip|HDRip|HDTV|DVDRip|x ?26[45]|h ?26[45]|HEVC|10bit)\\b.*$", ANY);
    /** "Bölüm", or "Blm" from downloaders that drop the Turkish letters. */
    private static final String EP = "(?:B\\S?l\\S?m|Episode|Ep)";
    private static final String GAP = "[ .,_-]*";
    private static final Pattern SEASON_FOLDER =
            Pattern.compile("^(?:(\\d{1,2})" + GAP + "(?:Sezon|Season)|(?:Sezon|Season|S)" + GAP + "(\\d{1,2}))$", ANY);
    private static final Pattern[] SEASON_EPISODE = {
            Pattern.compile("^(.*?)" + GAP + "\\bS(\\d{1,2})" + GAP + "E(\\d{1,3})\\b.*$", ANY),
            Pattern.compile("^(.*?)" + GAP + "\\b(\\d{1,2})x(\\d{2,3})\\b.*$", ANY),
            Pattern.compile("^(.*?)" + GAP + "\\b(\\d{1,2})" + GAP + "(?:Sezon|Season)" + GAP + "(\\d{1,3})" + GAP + EP
                    + "\\b.*$", ANY),
            Pattern.compile("^(.*?)" + GAP + "\\b(?:Sezon|Season)" + GAP + "(\\d{1,2})" + GAP + EP + GAP
                    + "(\\d{1,3})\\b.*$", ANY),
    };
    private static final Pattern[] EPISODE = {
            Pattern.compile("^(.*?)" + GAP + "\\b" + EP + GAP + "(\\d{1,4})\\b.*$", ANY),
            Pattern.compile("^(.*?)" + GAP + "\\b(\\d{1,4})" + GAP + EP + "\\b.*$", ANY),
            Pattern.compile("^()(\\d{1,3})(?:" + GAP + "\\D.*)?$", ANY),   // "01", "01 - Name": only in a named folder
    };
    /** Any other number after a name: "Ders 3", "Film 2 Alt Başlık". */
    private static final Pattern NUMBER = Pattern.compile("^(.*?\\p{L}.*?)[ .,_#(-]+(\\d{1,3})\\b.*$", ANY);
    private static final Pattern DATE = Pattern.compile("(?<!\\d)(20\\d\\d)([-_.]?)(0[1-9]|1[0-2])\\2(0[1-9]|[12]\\d|3[01])"
            + "(?:(?:[-_ ]| at )+([01]\\d|2[0-3])[-_.:]?([0-5]\\d))?(?![0-9]{3,}(?![0-9]))");
    private static final String[] MONTHS = {"Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz",
            "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"};

    private Library() {
    }

    static List<Section> arrange(List<Tablet.Video> videos) {
        Set<String> downloaders = downloaderFolders(videos);
        List<Entry> entries = new ArrayList<>();
        Map<String, Integer> folderSizes = new HashMap<>();
        for (Tablet.Video v : videos) {
            Entry e = read(v, downloaders.contains(v.file.folder));
            entries.add(e);
            if (e.folder != null) folderSizes.merge(e.folder, 1, Integer::sum);
        }

        Collator turkish = Collator.getInstance(TR);
        turkish.setStrength(Collator.SECONDARY);   // the same name in capitals is the same series
        Map<String, List<Entry>> series = new TreeMap<>(turkish);
        for (Entry e : entries) if (e.series != null) series.computeIfAbsent(e.series, k -> new ArrayList<>()).add(e);

        List<Section> sections = new ArrayList<>();
        Map<String, List<Entry>> folders = new TreeMap<>(turkish);
        Set<Entry> placed = new HashSet<>();
        for (Map.Entry<String, List<Entry>> s : series.entrySet()) {
            List<Entry> parts = s.getValue();
            if (!isSeries(parts)) continue;
            // A folder that holds nothing else gives the better name.
            String folder = parts.get(0).folder;
            for (Entry e : parts) if (folder == null || !folder.equals(e.folder)) folder = null;
            boolean whole = folder != null && folderSizes.get(folder) == parts.size();
            // Numbered videos stay in the folder somebody put them in; only real episodes leave a mixed one.
            if (!whole && folder != null && !parts.get(0).episode) continue;
            sections.add(series(whole ? folder : s.getKey(), parts, turkish));
            placed.addAll(parts);
        }
        Section downloads = new Section(DOWNLOADS, 0);
        for (Entry e : entries) {
            if (placed.contains(e)) continue;
            if (e.folder == null) downloads.items.add(new Item(e.video, e.title, e.title));
            else folders.computeIfAbsent(e.folder, k -> new ArrayList<>()).add(e);
        }
        downloads.items.sort((a, b) -> turkish.compare(a.title, b.title));
        if (!downloads.items.isEmpty()) sections.add(downloads);
        for (Map.Entry<String, List<Entry>> f : folders.entrySet()) {
            Section s = new Section(f.getKey(), f.getValue().get(0).device ? 2 : 1);
            f.getValue().sort((a, b) -> a.date != null && b.date != null ? b.date.compareTo(a.date)   // newest first
                    : a.date != null ? 1 : b.date != null ? -1 : natural(a, b, turkish));
            for (Entry e : f.getValue()) s.items.add(new Item(e.video, e.title, e.title));
            sections.add(s);
        }
        sections.sort((a, b) -> a.rank != b.rank ? a.rank - b.rank : turkish.compare(a.title, b.title));
        return sections;
    }

    /** At least two parts with different numbers; the same number twice is a second copy, unless seasons differ. */
    private static boolean isSeries(List<Entry> parts) {
        Set<Long> numbers = new HashSet<>();
        for (Entry e : parts) numbers.add(e.season * 10000L + e.number);
        return numbers.size() > 1 || (parts.size() > 1 && parts.get(0).episode && parts.get(0).id > 0);
    }

    private static Section series(String name, List<Entry> parts, Collator turkish) {
        boolean guess = true;
        boolean several = false;
        for (Entry e : parts) {
            guess &= e.episode && e.season == 0 && e.id > 0;
            several |= e.season > 0;
        }
        if (guess) {
            // The site numbers its files in order, so an episode number that starts over is the next season.
            parts.sort(Comparator.comparingLong(e -> e.id));
            int season = 1;
            int last = 0;
            for (Entry e : parts) {
                if (e.number <= last) season++;
                last = e.number;
                e.season = season;
            }
            several = season > 1;
        } else {
            parts.sort((a, b) -> natural(a, b, turkish));
        }
        Section s = new Section(name, 1);
        for (Entry e : parts) {
            String title = !e.episode ? e.title
                    : (several && e.season > 0 ? e.season + ". sezon " : "") + e.number + ". bölüm";
            s.items.add(new Item(e.video, title, e.episode ? name + "  ·  " + title : title));
        }
        return s;
    }

    private static int natural(Entry a, Entry b, Collator turkish) {
        if (a.series != null && b.series != null && turkish.compare(a.series, b.series) == 0) {
            if (a.season != b.season) return Integer.compare(a.season, b.season);
            if (a.number != b.number) return Integer.compare(a.number, b.number);
        }
        return turkish.compare(a.title, b.title);
    }

    private static Entry read(Tablet.Video v, boolean downloader) {
        Entry e = new Entry(v);
        int folderSeason = placeFolder(e, downloader);
        String base = v.file.base();
        Matcher m = ID.matcher(base);
        if (downloader && m.matches()) {
            base = m.group(1);
            e.id = Long.parseLong(m.group(2));
        }
        m = DATE.matcher(base);
        if (m.find() && (e.device || m.group(5) != null || !m.group(2).isEmpty())) {
            e.title = Integer.parseInt(m.group(4)) + " " + MONTHS[Integer.parseInt(m.group(3)) - 1] + " " + m.group(1)
                    + (m.group(5) == null ? "" : ", " + m.group(5) + ":" + m.group(6));
            e.date = m.group(1) + m.group(3) + m.group(4) + (m.group(5) == null ? "" : m.group(5) + m.group(6)) + base;
            return e;
        }
        e.title = clean(base);
        if (e.device) return e;
        for (Pattern p : SEASON_EPISODE) {
            m = p.matcher(e.title);
            if (m.matches() && name(e, m.group(1))) {
                e.season = Integer.parseInt(m.group(2));
                e.number = Integer.parseInt(m.group(3));
                e.episode = true;
                return e;
            }
        }
        for (Pattern p : EPISODE) {
            m = p.matcher(e.title);
            if (m.matches() && name(e, m.group(1))) {
                e.season = folderSeason;
                e.number = Integer.parseInt(m.group(2));
                e.episode = true;
                return e;
            }
        }
        m = NUMBER.matcher(e.title);
        if (m.matches() && name(e, m.group(1))) {
            e.season = folderSeason;
            e.number = Integer.parseInt(m.group(2));
        }
        return e;
    }

    /** The series' name; without one in the file's name, the folder's. False when there is neither. */
    private static boolean name(Entry e, String prefix) {
        String s = prefix.replaceAll("[ .,_(#-]+$", "");
        e.series = s.isEmpty() ? e.folder : s;
        return e.series != null;
    }

    /** Finds the heading the file's folder gives; returns the season when the folder is one ("Dizi/Sezon 2"). */
    private static int placeFolder(Entry e, boolean downloader) {
        String[] path = e.video.file.folder.split("/");
        int last = path.length - 1;
        int season = 0;
        e.device = path[0].equals("DCIM");
        Matcher m = SEASON_FOLDER.matcher(path[last]);
        if (last > 0 && m.matches()) {
            season = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
            last--;
        }
        String name = path[last];
        if (e.device) {
            String known = name.toLowerCase(Locale.ROOT);
            e.folder = known.equals("camera") || known.equals("dcim") ? "Kamera"
                    : known.startsWith("screen") ? "Ekran kayıtları" : clean(name);
        } else if (!downloader && !PLAIN.contains(name.toLowerCase(Locale.ROOT))) {
            e.folder = clean(name);
        }
        return season;
    }

    /** Folders where most names end in a long number that is no year: a downloader's, not one somebody named. */
    private static Set<String> downloaderFolders(List<Tablet.Video> videos) {
        Map<String, Integer> balance = new HashMap<>();
        for (Tablet.Video v : videos) {
            Matcher m = ID.matcher(v.file.base());
            boolean id = m.matches() && !YEAR.matcher(m.group(2)).matches() && !v.file.folder.startsWith("DCIM")
                    && !DATE.matcher(v.file.base()).find();
            balance.merge(v.file.folder, id ? 1 : -1, Integer::sum);
        }
        Set<String> found = new HashSet<>();
        for (Map.Entry<String, Integer> e : balance.entrySet()) if (e.getValue() > 0) found.add(e.getKey());
        return found;
    }

    private static String clean(String name) {
        String s = name.replace('_', ' ').trim();
        if (s.indexOf(' ') < 0) s = s.replace('.', ' ');
        s = s.replaceAll("\\s+", " ").trim();
        String cut = QUALITY.matcher(s).replaceFirst("").trim();
        return !cut.isEmpty() ? cut : s.isEmpty() ? name : s;
    }
}
