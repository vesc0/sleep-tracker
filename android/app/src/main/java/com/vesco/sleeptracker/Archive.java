package com.vesco.sleeptracker;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

final class Archive extends SQLiteOpenHelper {
    private static Archive instance;
    final File root;
    final SharedPreferences prefs;
    private final Map<String, Night> cached = new HashMap<>();
    private Night detail;

    private void invalidate(String id) {
        cached.remove(id);
        if (detail != null && detail.id.equals(id))
            detail = null;
    }
    static synchronized Archive of(Context c) {
        if (instance == null)
            instance = new Archive(c.getApplicationContext());
        return instance;
    }
    private Archive(Context c) {
        super(c, "nights.db", null, 3);
        root = new File(c.getNoBackupFilesDir(), "nights");
        prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        setWriteAheadLoggingEnabled(true);
    }
    @Override
    public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }
    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE night(id TEXT PRIMARY KEY,start INTEGER,end INTEGER,enabled INTEGER,rate "
            + "INTEGER,quality TEXT NOT NULL DEFAULT 'PCM16',full INTEGER,resume INTEGER,finished INTEGER DEFAULT 0,interrupted INTEGER "
            + "DEFAULT 0,rating INTEGER DEFAULT 0,note TEXT DEFAULT '',tags INTEGER DEFAULT 0,sample "
            + "INTEGER DEFAULT 0)");
        db.execSQL("CREATE INDEX nights_start ON night(start)");
        db.execSQL("CREATE TABLE segment(id TEXT PRIMARY KEY,night TEXT REFERENCES night(id) ON DELETE "
            + "CASCADE,start INTEGER,length INTEGER,power REAL,peak REAL,pending INTEGER,labels "
            + "INTEGER DEFAULT 0,dismissed INTEGER DEFAULT 0)");
        db.execSQL("CREATE INDEX segments_time ON segment(night,start)");
        db.execSQL("CREATE TABLE detection(segment TEXT REFERENCES segment(id) ON DELETE CASCADE,sound "
            + "INTEGER,lo INTEGER,hi INTEGER)");
        db.execSQL("CREATE INDEX detection_segment ON detection(segment,lo)");
        db.execSQL("CREATE TABLE gap(night TEXT REFERENCES night(id) ON DELETE CASCADE,start INTEGER,end "
            + "INTEGER DEFAULT 0,reason TEXT)");
        createReviews(db);
    }
    @Override
    public void onUpgrade(SQLiteDatabase db, int old, int next) {
        if (old < 2)
            createReviews(db);
        if (old < 3) {
            db.execSQL("ALTER TABLE night ADD COLUMN quality TEXT NOT NULL DEFAULT 'PCM16'");
            db.execSQL("UPDATE night SET quality=CASE WHEN rate>=44100 THEN 'PCM44' ELSE 'PCM16' END");
        }
        if (next > 3)
            throw new IllegalStateException("Unknown archive version");
    }
    private static void createReviews(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE episode_review(night TEXT REFERENCES night(id) ON DELETE CASCADE,"
            + "sound INTEGER,start INTEGER,end INTEGER,labels INTEGER,dismissed INTEGER,"
            + "PRIMARY KEY(night,sound,start))");
    }
    SQLiteDatabase db() {
        return getWritableDatabase();
    }
    File folder(String id) {
        return new File(root, id);
    }
    File audioWav(String id, String clip) {
        return new File(folder(id), clip + ".wav");
    }
    File audioAac(String id, String clip) {
        return new File(folder(id), clip + ".m4a");
    }
    File audio(String id, String clip) {
        File aac = audioAac(id, clip);
        return aac.isFile() ? aac : audioWav(id, clip);
    }
    synchronized void recover() {
        db().execSQL("UPDATE gap SET end=(SELECT end FROM night WHERE id=gap.night) WHERE end=0 AND night IN "
            + "(SELECT id FROM night WHERE finished=0)");
        db().execSQL("UPDATE night SET finished=1,interrupted=1 WHERE finished=0");
        cached.clear();
        // Drop files written before a crash could commit their segment. Preserve expired clip metadata.
        File[] folders = root.listFiles();
        if (folders == null)
            return;
        for (File dir : folders) {
            Set<String> keep = new HashSet<>();
            try (
                Cursor c = db().rawQuery("SELECT full FROM night WHERE id=?", new String[] {dir.getName()})) {
                if (c.moveToFirst() && c.getInt(0) != 0) {
                    keep.add("full.wav");
                    keep.add("full.m4a");
                }
            }
            try (Cursor c = db().rawQuery("SELECT id FROM segment WHERE night=? AND (pending=1 OR labels<>0)",
                     new String[] {dir.getName()})) {
                while (c.moveToNext()) {
                    keep.add(c.getString(0) + ".wav");
                    keep.add(c.getString(0) + ".m4a");
                }
            }
            File[] files = dir.listFiles();
            if (files != null)
                for (File f : files)
                    if (!keep.contains(f.getName()))
                        f.delete();
            if (keep.isEmpty())
                dir.delete();
        }
    }
    Night begin(Night.Quality quality) throws IOException {
        Night n = new Night();
        n.id = UUID.randomUUID().toString();
        n.start = n.end = System.currentTimeMillis();
        n.enabled = prefs.getInt("sounds", 7);
        n.quality = quality;
        n.rate = n.quality.rate;
        n.full = prefs.getBoolean("full", false);
        n.resume = prefs.getBoolean("resume", true);
        if (!folder(n.id).mkdirs())
            throw new IOException("Could not create the session folder.");
        insertNight(n);
        return n;
    }
    void insertNight(Night n) {
        db().execSQL(
            "INSERT INTO night(id,start,end,enabled,rate,quality,full,resume,finished,sample,rating,tags,note) "
                + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
            new Object[] {n.id, n.start, n.end, n.enabled, n.rate, n.quality.name(), n.full ? 1 : 0,
                n.resume ? 1 : 0, n.finished ? 1 : 0, n.sample ? 1 : 0, n.rating, n.tags, n.note});
    }
    void segment(Night n, Night.Segment s) {
        SQLiteDatabase db = db();
        db.beginTransaction();
        try {
            db.execSQL("INSERT INTO segment(id,night,start,length,power,peak,pending,labels) "
                    + "VALUES(?,?,?,?,?,?,?,?)",
                new Object[] {s.id, n.id, s.start, s.length, s.power, s.peak, s.pending ? 1 : 0, s.labels});
            db.execSQL("UPDATE night SET end=max(end,?) WHERE id=?", new Object[] {s.start + s.length, n.id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
    void gap(String id, long start, String reason) {
        db().execSQL("INSERT INTO gap(night,start,reason) VALUES(?,?,?)", new Object[] {id, start, reason});
        db().execSQL("UPDATE night SET end=max(end,?) WHERE id=?", new Object[] {start, id});
    }
    void closeGap(String id, long end) {
        db().execSQL("UPDATE gap SET end=max(start,?) WHERE night=? AND end=0", new Object[] {end, id});
    }
    void finish(String id, long end, boolean interrupted) {
        SQLiteDatabase db = db();
        db.beginTransaction();
        try {
            closeGap(id, end);
            db.execSQL("UPDATE night SET finished=1,end=max(end,?),interrupted=? WHERE id=?",
                new Object[] {end, interrupted ? 1 : 0, id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
    synchronized void classified(String id, Map<Night.Segment, List<Night.Window>> results) {
        if (results.isEmpty())
            return;
        SQLiteDatabase db = db();
        db.beginTransaction();
        try {
            for (Map.Entry<Night.Segment, List<Night.Window>> entry : results.entrySet()) {
                Night.Segment s = entry.getKey();
                List<Night.Window> windows = entry.getValue();
                int labels = 0;
                for (Night.Window w : windows) {
                    labels |= w.sound.bit;
                    db.execSQL("INSERT INTO detection VALUES(?,?,?,?)",
                        new Object[] {s.id, w.sound.ordinal(), w.from, w.to});
                }
                db.execSQL("UPDATE segment SET pending=0,labels=? WHERE id=?", new Object[] {labels, s.id});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        invalidate(id);
        for (Map.Entry<Night.Segment, List<Night.Window>> entry : results.entrySet()) {
            if (entry.getValue().isEmpty()) {
                Night.Segment s = entry.getKey();
                audioWav(id, s.id).delete();
                audioAac(id, s.id).delete();
            }
        }
    }
    synchronized void checkIn(String id, int rating, int tags, String note) {
        db().execSQL(
            "UPDATE night SET rating=?,tags=?,note=? WHERE id=?", new Object[] {rating, tags, note, id});
        invalidate(id);
    }
    synchronized void edit(String id, String clip, int labels, boolean dismissed) {
        db().execSQL("UPDATE segment SET labels=?,dismissed=? WHERE id=? AND night=?",
            new Object[] {labels, dismissed ? 1 : 0, clip, id});
        invalidate(id);
    }
    synchronized void saveReview(String id, Night.EpisodeReview review) {
        SQLiteDatabase db = db();
        if (!review.dismissed && review.labels == review.sound.bit) {
            db.delete("episode_review", "night=? AND sound=? AND start=?",
                new String[] {id, Integer.toString(review.sound.ordinal()), Long.toString(review.start)});
        } else {
            db.execSQL("INSERT OR REPLACE INTO episode_review(night,sound,start,end,labels,dismissed) "
                    + "VALUES(?,?,?,?,?,?)",
                new Object[] {id, review.sound.ordinal(), review.start, review.end, review.labels,
                    review.dismissed ? 1 : 0});
        }
        invalidate(id);
    }
    synchronized Night load(String id) {
        if (detail == null || !detail.id.equals(id))
            detail = readNight(id, false);
        return detail;
    }
    private synchronized Night summary(String id) {
        Night summary = cached.get(id);
        if (summary == null) {
            summary = readNight(id, true);
            if (summary != null)
                cached.put(id, summary);
        }
        return summary;
    }
    private Night readNight(String id, boolean summary) {
        Night n = new Night();
        n.id = id;
        try (Cursor c = db().rawQuery(
                 "SELECT start,end,enabled,rate,quality,full,resume,finished,interrupted,rating,note,tags,sample "
                     + "FROM night WHERE id=?",
                 new String[] {id})) {
            if (!c.moveToFirst())
                return null;
            n.start = c.getLong(0);
            n.end = c.getLong(1);
            n.enabled = c.getInt(2);
            n.rate = c.getInt(3);
            try {
                n.quality = Night.Quality.valueOf(c.getString(4));
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new IllegalStateException("Session has an unsupported recording quality.", e);
            }
            n.full = c.getInt(5) != 0;
            n.resume = c.getInt(6) != 0;
            n.finished = c.getInt(7) != 0;
            n.interrupted = c.getInt(8) != 0;
            n.rating = c.getInt(9);
            n.note = c.getString(10);
            n.tags = c.getInt(11);
            n.sample = c.getInt(12) != 0;
        }
        Map<String, Night.Segment> byId = new HashMap<>();
        try (Cursor c = db().rawQuery(
                 "SELECT id,start,length,power,peak,pending,labels,dismissed FROM segment WHERE night=?"
                     + (summary ? " AND labels<>0 AND dismissed=0" : "") + " ORDER BY start",
                 new String[] {id})) {
            while (c.moveToNext()) {
                Night.Segment s = new Night.Segment();
                s.id = c.getString(0);
                s.start = c.getLong(1);
                s.length = c.getLong(2);
                s.power = c.getDouble(3);
                s.peak = c.getDouble(4);
                s.pending = c.getInt(5) != 0;
                s.labels = c.getInt(6);
                s.dismissed = c.getInt(7) != 0;
                n.segments.add(s);
                byId.put(s.id, s);
            }
        }
        try (Cursor c = db().rawQuery("SELECT d.segment,d.sound,d.lo,d.hi FROM detection d JOIN segment s ON "
                     + "d.segment=s.id WHERE s.night=?"
                     + (summary ? " AND s.labels<>0 AND s.dismissed=0" : "") + " ORDER BY d.lo",
                 new String[] {id})) {
            while (c.moveToNext())
                byId.get(c.getString(0))
                    .windows.add(
                        new Night.Window(Night.Sound.values()[c.getInt(1)], c.getLong(2), c.getLong(3)));
        }
        try (Cursor c = db().rawQuery(
                 "SELECT start,end,reason FROM gap WHERE night=? ORDER BY start", new String[] {id})) {
            while (c.moveToNext()) {
                Night.Gap g = new Night.Gap();
                g.start = c.getLong(0);
                g.end = c.getLong(1);
                g.reason = c.getString(2);
                n.gaps.add(g);
            }
        }
        try (Cursor c = db().rawQuery("SELECT sound,start,end,labels,dismissed FROM episode_review "
                     + "WHERE night=? ORDER BY start", new String[] {id})) {
            while (c.moveToNext())
                n.reviews.add(new Night.EpisodeReview(Night.Sound.values()[c.getInt(0)], c.getLong(1),
                    c.getLong(2), c.getInt(3), c.getInt(4) != 0));
        }
        n.summarize();
        if (summary) {
            // History keeps only counts. Audio timing and levels are loaded for one open night.
            n.segments.clear();
            n.episodes.clear();
            n.gaps.clear();
            try (Cursor c =
                     db().rawQuery("SELECT coalesce(sum(length),0) FROM segment WHERE night=? AND pending=1",
                         new String[] {id})) {
                c.moveToFirst();
                n.pendingMs = c.getLong(0);
            }
        }
        return n;
    }
    List<Night> history() {
        List<Night> result = new ArrayList<>();
        try (Cursor c = db().rawQuery("SELECT id FROM night WHERE finished=1 ORDER BY start DESC", null)) {
            while (c.moveToNext()) {
                Night n = summary(c.getString(0));
                if (n != null)
                    result.add(n);
            }
        }
        return result;
    }
    synchronized void delete(String id) {
        db().delete("night", "id=? AND finished=1", new String[] {id});
        invalidate(id);
        File[] files = folder(id).listFiles();
        if (files != null)
            for (File f : files) f.delete();
        folder(id).delete();
    }
    static boolean isFullRecordingFile(String name) {
        return "full.wav".equals(name) || "full.m4a".equals(name);
    }
    long manageAudio(Integer days) throws IOException {
        long bytes = 0, cutoff = days == null ? 0 : System.currentTimeMillis() - days * 86400000L;
        for (Night n : history()) {
            File[] files = folder(n.id).listFiles();
            if (files == null)
                continue;
            for (File f : files) {
                String name = f.getName();
                if (name.endsWith(".wav") || name.endsWith(".m4a")) {
                    if (days != null && n.pendingMs == 0 && n.end <= cutoff && isFullRecordingFile(name)) {
                        if (!f.delete() && f.exists())
                            throw new IOException("Could not remove " + name);
                    } else
                        bytes += f.length();
                }
            }
        }
        return bytes;
    }
    void export(OutputStream output, List<Night> nights, boolean audio) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(output))) {
            for (Night summary : nights) {
                if (summary.sample)
                    continue;
                Night n = load(summary.id);
                if (n == null)
                    throw new IOException("The selected session is unavailable.");
                JSONObject meta = new JSONObject();
                meta.put("schemaVersion", 1)
                    .put("id", n.id)
                    .put("startedAtMs", n.start)
                    .put("endedAtMs", n.end)
                    .put("recordedMs", n.duration)
                    .put("interrupted", n.interrupted)
                    .put("notes", n.note)
                    .put("sleepRating", n.rating == 0 ? JSONObject.NULL : n.rating)
                    .put("sampleRate", n.rate)
                    .put("recordingQuality", n.quality.name().toLowerCase(Locale.ROOT))
                    .put("keepFullAudio", n.full)
                    .put("autoResume", n.resume)
                    .put("sounds", labels(n.enabled));
                JSONArray tags = new JSONArray(), gaps = new JSONArray(), segments = new JSONArray(),
                          reviews = new JSONArray();
                for (int i = 0; i < Night.TAGS.length; i++)
                    if ((n.tags & (1 << i)) != 0)
                        tags.put(Night.TAGS[i]);
                for (Night.Gap g : n.gaps)
                    gaps.put(
                        new JSONObject().put("startMs", g.start).put("endMs", g.end).put("reason", g.reason));
                for (Night.Segment s : n.segments) {
                    JSONArray ws = new JSONArray();
                    for (Night.Window w : s.windows)
                        ws.put(new JSONObject()
                                .put("sound", w.sound.title)
                                .put("fromMs", w.from)
                                .put("toMs", w.to));
                    segments.put(new JSONObject()
                            .put("id", s.id)
                            .put("startMs", s.start)
                            .put("lengthMs", s.length)
                            .put("meanSquare", s.power)
                            .put("peak", s.peak)
                            .put("pending", s.pending)
                            .put("dismissed", s.dismissed)
                            .put("labels", labels(s.labels))
                            .put("windows", ws));
                }
                for (Night.EpisodeReview review : n.reviews)
                    reviews.put(new JSONObject().put("sound", review.sound.title)
                            .put("startMs", review.start)
                            .put("endMs", review.end)
                            .put("labels", labels(review.labels))
                            .put("dismissed", review.dismissed));
                meta.put("tags", tags).put("gaps", gaps).put("segments", segments)
                    .put("episodeReviews", reviews);
                zip.putNextEntry(new ZipEntry(n.id + "/night.json"));
                zip.write(meta.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
                File[] files = audio ? folder(n.id).listFiles() : null;
                if (files != null)
                    for (File f : files)
                        if (f.getName().endsWith(".wav") || f.getName().endsWith(".m4a")) {
                            zip.putNextEntry(new ZipEntry(n.id + "/" + f.getName()));
                            java.nio.file.Files.copy(f.toPath(), zip);
                            zip.closeEntry();
                        }
            }
        }
    }
    private JSONArray labels(int mask) {
        JSONArray arr = new JSONArray();
        for (Night.Sound s : Night.Sound.values())
            if ((s.bit & mask) != 0)
                arr.put(s.title);
        return arr;
    }
}
