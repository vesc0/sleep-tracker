package com.vesco.sleeptracker;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import android.content.SharedPreferences;

/** Archive times and classification windows are in milliseconds. */
final class Night {
    enum Quality {
        COMPACT("Compact · AAC 32 kbps", 16000, 32000),
        STANDARD("Standard · AAC 64 kbps", 44100, 64000),
        HIGH("High · AAC 128 kbps", 44100, 128000),
        PCM16("Raw · PCM 16 kHz", 16000, 0),
        PCM44("Raw · PCM 44.1 kHz", 44100, 0);

        final String title;
        final int rate, bitrate;

        Quality(String title, int rate, int bitrate) {
            this.title = title;
            this.rate = rate;
            this.bitrate = bitrate;
        }

        boolean compressed() {
            return bitrate > 0;
        }

        int megabytesPerHour() {
            int bitsPerSecond = compressed() ? bitrate : rate * 16;
            return Math.round(bitsPerSecond * 3600f / 8_000_000);
        }

        static Quality preference(SharedPreferences preferences) {
            String saved = preferences.getString("recordingQuality", null);
            if (saved != null) {
                try {
                    return valueOf(saved.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    throw new IllegalStateException("Saved recording quality is unsupported.", e);
                }
            }
            return preferences.getBoolean("high", false) ? PCM44 : STANDARD;
        }
    }

    enum Sound {
        SNORING("Snoring", 12000, 0xffc4ccff),
        SPEECH("Sleep talking", 4000, 0xff68debf),
        COUGH("Coughing", 3000, 0xffffa65e);
        final String title;
        final int gap, color, bit;
        Sound(String title, int gap, int color) {
            this.title = title;
            this.gap = gap;
            this.color = color;
            this.bit = 1 << ordinal();
        }
    }
    static final String[] TAGS = {
        "Late caffeine", "Congestion", "Side sleeping", "Back sleeping", "Stomach sleeping",
        "Late snack", "Late dinner", "Heavy meal", "Alcohol", "Late exercise"};
    static final int[] TAG_ORDER = {0, 5, 6, 7, 8, 9, 1, 2, 3, 4};
    static final class Window {
        final Sound sound;
        final long from, to;
        Window(Sound sound, long from, long to) {
            this.sound = sound;
            this.from = from;
            this.to = to;
        }
    }
    static final class Segment {
        String id;
        long start, length;
        int labels;
        boolean pending, dismissed;
        double power, peak;
        final List<Window> windows = new ArrayList<>();
        String titles() {
            List<String> names = new ArrayList<>();
            for (Sound s : Sound.values())
                if ((labels & s.bit) != 0)
                    names.add(s.title);
            return String.join(" · ", names);
        }
    }
    static final class Gap {
        long start, end;
        String reason;
    }
    static final class Episode {
        Sound sound;
        long start, end, detected;
        EpisodeReview review;
        final List<Segment> clips = new ArrayList<>();
        int labels() {
            return review == null ? sound.bit : review.labels;
        }
        String title() {
            List<String> names = new ArrayList<>();
            for (Sound s : Sound.values())
                if ((labels() & s.bit) != 0)
                    names.add(s.title);
            return names.isEmpty() ? sound.title : String.join(" · ", names);
        }
    }
    static final class EpisodeReview {
        final Sound sound;
        final long start, end;
        final int labels;
        final boolean dismissed;
        EpisodeReview(Sound sound, long start, long end, int labels, boolean dismissed) {
            this.sound = sound;
            this.start = start;
            this.end = end;
            this.labels = labels;
            this.dismissed = dismissed;
        }
        String id() {
            return sound.ordinal() + ":" + start;
        }
    }
    String id, note = "";
    long start, end;
    int enabled, rate, rating, tags, totalEpisodes;
    Quality quality = Quality.PCM16;
    boolean full, resume, finished, interrupted, sample;
    final List<Gap> gaps = new ArrayList<>();
    final List<Segment> segments = new ArrayList<>();
    final List<Episode> episodes = new ArrayList<>();
    final List<EpisodeReview> reviews = new ArrayList<>();
    long duration, pendingMs;
    final int[] counts = new int[Sound.values().length];
    int episodeCount(int filter) {
        if (filter < 0)
            return totalEpisodes;
        if (filter >= counts.length)
            throw new IllegalArgumentException("Invalid sound filter.");
        return counts[filter];
    }
    void summarize() {
        duration = end - start;
        for (Gap g : gaps) duration -= Math.max(0, Math.min(end, g.end == 0 ? end : g.end) - g.start);
        duration = Math.max(0, duration);
        pendingMs = 0;
        for (Segment s : segments)
            if (s.pending)
                pendingMs += s.length;
        episodes.clear();
        for (Sound sound : Sound.values()) {
            Episode current = null;
            for (Segment s : segments) {
                if (s.dismissed || (s.labels & sound.bit) == 0)
                    continue;
                boolean timed = false;
                for (Window w : s.windows)
                    if (w.sound == sound) {
                        current = join(current, sound, s, w.from, w.to);
                        timed = true;
                    }
                if (!timed)
                    current = join(current, sound, s, 0, s.length);
            }
        }
        episodes.removeIf(episode -> episode.review != null && episode.review.dismissed);
        Arrays.fill(counts, 0);
        for (Episode episode : episodes)
            for (Sound sound : Sound.values())
                if ((episode.labels() & sound.bit) != 0)
                    counts[sound.ordinal()]++;
        totalEpisodes = episodes.size();
        episodes.sort(Comparator.comparingLong(e -> e.start));
    }
    private Episode join(Episode e, Sound sound, Segment s, long from, long to) {
        long start = s.start + Math.max(0, from), end = s.start + Math.min(s.length, to);
        if (end <= start)
            return e;
        EpisodeReview review = reviewFor(sound, start);
        boolean split = e == null || e.review != review || start - e.end > sound.gap;
        if (!split)
            for (Gap g : gaps)
                if (g.start >= e.end && g.start < start) {
                    split = true;
                    break;
                }
        if (split) {
            e = new Episode();
            e.start = start;
            e.end = start;
            e.sound = sound;
            e.review = review;
            episodes.add(e);
        }
        e.detected += Math.max(0, end - Math.max(e.end, start));
        e.end = Math.max(e.end, end);
        if (e.clips.isEmpty() || e.clips.get(e.clips.size() - 1) != s)
            e.clips.add(s);
        return e;
    }
    private EpisodeReview reviewFor(Sound sound, long at) {
        for (EpisodeReview review : reviews)
            if (review.sound == sound && review.start <= at && review.end > at)
                return review;
        return null;
    }
    static double db(double power) {
        return 10 * Math.log10(Math.max(power, 1e-12));
    }
    static double averageLevel(List<Segment> segments) {
        double total = 0;
        long duration = 0;
        for (Segment s : segments) {
            total += s.power * s.length;
            duration += s.length;
        }
        return db(total / Math.max(1, duration));
    }
    static double percentile(List<Segment> segments, double fraction) {
        double[] sorted = segments.stream().mapToDouble(s -> s.power).sorted().toArray();
        return db(sorted[(int) ((sorted.length - 1) * fraction)]);
    }
    static String durationText(long ms) {
        long seconds = Math.max(0, ms / 1000), minutes = seconds / 60;
        if (minutes >= 60)
            return String.format(Locale.getDefault(), "%dh %02dm", minutes / 60, minutes % 60);
        return minutes == 0 ? seconds + "s" : minutes + "m " + seconds % 60 + "s";
    }
    static ZonedDateTime local(long ms) {
        return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault());
    }
    static String format(long ms, String pattern) {
        return local(ms).format(DateTimeFormatter.ofPattern(pattern));
    }
    static LocalDate nightDate(long ms) {
        ZonedDateTime local = local(ms);
        return local.toLocalDate().minusDays(local.getHour() < 12 ? 1 : 0);
    }
}
