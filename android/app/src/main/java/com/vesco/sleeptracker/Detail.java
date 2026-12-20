package com.vesco.sleeptracker;

import android.app.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

final class Detail {
    final MainActivity a;
    final UI ui;
    final Set<String> expanded = new HashSet<>();
    final Map<String, File> episodeAudio = new HashMap<>();
    final Map<String, float[]> waveformCache = new HashMap<>();
    final Map<String, Double> episodeStartFractions = new HashMap<>();
    boolean dismissed;
    boolean pendingRecordingScroll;
    String highlightedEpisodeKey;
    int limit = 35;
    Signal wave;
    FullWaveform fullWave;
    File fullRecording;
    TextView fullTime;
    double fullStartFraction;
    Detail(MainActivity a) {
        this.a = a;
        this.ui = a.ui;
    }
    void reset() {
        for (File file : episodeAudio.values())
            file.delete();
        episodeAudio.clear();
        waveformCache.clear();
        episodeStartFractions.clear();
        expanded.clear();
        dismissed = false;
        pendingRecordingScroll = false;
        highlightedEpisodeKey = null;
        limit = 35;
        wave = null;
        fullStartFraction = 0;
    }
    void tick() {
        if (wave != null && a.player != null)
            wave.invalidate();
        if (fullWave != null && fullRecording != null && fullRecording.equals(a.playing)
            && a.player != null) {
            fullWave.invalidate();
            if (fullTime != null && !fullWave.dragging()) {
                Night n = a.selected();
                if (n != null)
                    fullTime.setText(Night.format(n.start + a.player.getCurrentPosition(), "HH:mm:ss"));
            }
        }
    }
    void delete() {
        Night n = a.selected();
        if (n == null || a.busy())
            return;
        ui.confirm("Delete this session?", "This permanently deletes the session and its recordings.",
            "Delete session", true, () -> {
                a.stopPlayer();
                a.select(a.tab);
                a.work(() -> {
                    a.archive.delete(n.id);
                    Tracker.retention(a.archive);
                });
            });
    }
    void show(LinearLayout body, Night n) {
        LinearLayout summary = ui.card(body);
        ui.line(summary, "Summary", 18, UI.TEXT, true, 0);
        LinearLayout dateTimeRow = ui.row();
        dateTimeRow.setGravity(Gravity.CENTER_VERTICAL);
        ui.add(summary, dateTimeRow, 7);
        LinearLayout.LayoutParams calLp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
        calLp.rightMargin = ui.dp(5);
        dateTimeRow.addView(new UI.Glyph(a, "Calendar", UI.MUTED), calLp);
        ui.weighted(dateTimeRow, ui.text(compactDates(n.start, n.end), 13, UI.MUTED, false));
        LinearLayout.LayoutParams clkLp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
        clkLp.leftMargin = ui.dp(8);
        clkLp.rightMargin = ui.dp(4);
        dateTimeRow.addView(new UI.Glyph(a, "History", UI.MUTED), clkLp);
        dateTimeRow.addView(ui.text(
            Night.format(n.start, "HH:mm") + " – " + Night.format(n.end, "HH:mm"),
            13, UI.MUTED, false));
        LinearLayout metrics = ui.row();
        ui.add(summary, metrics, 10);
        metric(metrics, "Duration", Night.durationText(n.duration), UI.durationColor(n.duration));
        View space = new View(a);
        metrics.addView(space, new LinearLayout.LayoutParams(ui.dp(8), 1));
        metric(metrics, "Episodes", "" + n.episodes.size(),
            n.pendingMs > 0 ? UI.MUTED : UI.countColor(n.episodes.size()));
        View space2 = new View(a);
        metrics.addView(space2, new LinearLayout.LayoutParams(ui.dp(8), 1));
        ratingMetric(metrics, n);
        List<String> tags = new ArrayList<>();
        for (int i = 0; i < Night.TAGS.length; i++)
            if ((n.tags & (1 << i)) != 0)
                tags.add(Night.TAGS[i]);
        if (!tags.isEmpty()) {
            LinearLayout tagRow = ui.row();
            tagRow.setGravity(Gravity.TOP);
            ui.add(summary, tagRow, 6);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
            iconLp.topMargin = ui.dp(2);
            iconLp.rightMargin = ui.dp(6);
            tagRow.addView(new UI.Glyph(a, "Tag", UI.MUTED), iconLp);
            TextView tagsView = ui.text(String.join(" · ", tags), 14, UI.MUTED, false);
            ui.weighted(tagRow, tagsView);
            tagRow.setOnClickListener(v -> {
                if (!a.busy()) checkIn(n);
            });
        }
        if (!n.note.isEmpty()) {
            LinearLayout noteRow = ui.row();
            noteRow.setGravity(Gravity.TOP);
            ui.add(summary, noteRow, 6);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
            iconLp.topMargin = ui.dp(3);
            iconLp.rightMargin = ui.dp(6);
            noteRow.addView(new UI.Glyph(a, "Note", UI.MUTED), iconLp);
            TextView noteView = ui.text(n.note, 15, UI.TEXT, false);
            ui.weighted(noteRow, noteView);
            noteView.setMaxLines(4);
            noteView.setVerticalScrollBarEnabled(true);
            noteView.setMovementMethod(new android.text.method.ScrollingMovementMethod());
            noteView.setOnTouchListener((v, event) -> {
                if (v.canScrollVertically(1) || v.canScrollVertically(-1))
                    v.getParent().requestDisallowInterceptTouchEvent(
                        event.getAction() != android.view.MotionEvent.ACTION_UP
                            && event.getAction() != android.view.MotionEvent.ACTION_CANCEL);
                return false;
            });
            noteView.setOnClickListener(v -> {
                if (!a.busy()) checkIn(n);
            });
        }
        if (n.sample)
            ui.line(summary, "Sample session · Audio unavailable", 13, UI.MUTED, false, 6);
        if (!n.gaps.isEmpty()) {
            String label = n.gaps.size() + (n.gaps.size() == 1 ? " interruption" : " interruptions");
            ui.rowAction(summary, label, "Details", () -> interruptions(n));
        }
        if (n.interrupted)
            ui.line(summary, "Listening ended early. This session may be incomplete.",
                13, UI.AMBER, false, 6);
        File full = a.archive.audio(n.id, "full");
        fullRecording = n.full && full.isFile() ? full : null;
        fullWave = null;
        fullTime = null;
        if (n.id.equals(Analysis.running))
            a.progress =
                ui.line(body, "Analyzing recording… " + Analysis.percent + "% · Keep Sleep tracker open.", 15,
                    UI.ACCENT, false, 18);
        else if (n.pendingMs > 0) {
            int percent =
                (int) Math.max(0, Math.min(99, 100 - 100.0 * n.pendingMs / Math.max(1, n.duration)));
            ui.line(body, percent + "% analyzed", 14, UI.MUTED, false, 14);
            ui.enable(ui.action(body, "Analyze remaining audio", () -> Analysis.start(a, n.id)), !a.busy());
        }
        LinearLayout levels = ui.card(body);
        if (pendingRecordingScroll) {
            levels.post(() -> {
                a.scroll.smoothScrollTo(0, levels.getTop());
                pendingRecordingScroll = false;
            });
        }
        ui.line(levels, "Recording levels", 18, UI.TEXT, true, 0);
        if (!n.segments.isEmpty()) {
            String quiet = UI.db(Night.percentile(n.segments, .1)),
                   typical = UI.db(Night.percentile(n.segments, .5));
            String average = UI.db(Night.averageLevel(n.segments)), peak = peak(n.segments);
            levelRow(levels, "Quiet", quiet, "Typical", typical, 10);
            levelRow(levels, "Average", average, "Peak", peak, 6);
        } else
            ui.line(levels, "Level measurements are unavailable.", 14, UI.MUTED, false, 8);
        if (fullRecording != null) {
            View divider = new View(a);
            divider.setBackgroundColor(UI.SOFT);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, ui.dp(1));
            dlp.topMargin = ui.dp(12);
            dlp.bottomMargin = ui.dp(10);
            levels.addView(divider, dlp);
            ui.line(levels, "Full recording", 15, UI.TEXT, true, 0);
        }
        if (n.duration > 0) {
            if (fullRecording != null) {
                fullWave = new FullWaveform(n, fullRecording);
                levels.addView(fullWave, new LinearLayout.LayoutParams(-1, ui.dp(88)));
            } else {
                levels.addView(new Timeline(n), new LinearLayout.LayoutParams(-1, ui.dp(83)));
            }
            LinearLayout times = ui.row();
            levels.addView(times);
            ui.weighted(times, ui.text(Night.format(n.start, "HH:mm"), 12, UI.MUTED, false));
            times.addView(ui.text(Night.format(n.end, "HH:mm"), 12, UI.MUTED, false));
            if (fullRecording != null) {
                boolean active = fullRecording.equals(a.playing) && a.player != null;
                boolean playingNow = active && a.player.isPlaying();
                LinearLayout controls = ui.row();
                ui.add(levels, controls, 8);
                FrameLayout playPause = ui.iconButton(playingNow ? "Pause" : "Play",
                    playingNow ? UI.BG : UI.ACCENT, playingNow ? UI.ACCENT : UI.CARD,
                    playingNow ? "Pause full recording" : "Play full recording",
                    () -> a.play(fullRecording, fullStartFraction, true));
                ui.enable(playPause, !RecordingService.active);
                controls.addView(playPause, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));
                FrameLayout stop = ui.iconButton("Stop", UI.MUTED, UI.CARD,
                    "Stop full recording", () -> {
                        a.stopPlayer();
                        fullStartFraction = 0;
                        a.render(true);
                    });
                ui.enable(stop, (active || fullStartFraction > 0) && !RecordingService.active);
                LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40));
                stopLp.leftMargin = ui.dp(6);
                controls.addView(stop, stopLp);
                controls.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
                int pos = active ? a.player.getCurrentPosition() : (int) Math.round(n.duration * fullStartFraction);
                fullTime = ui.text(Night.format(n.start + pos, "HH:mm:ss"), 14, UI.TEXT, false);
                controls.addView(fullTime);
            }
        }
        if (highlightedEpisodeKey != null) {
            for (Night.Episode e : n.episodes)
                if (episodeKey(e).equals(highlightedEpisodeKey)) {
                    TextView scope = ui.line(levels, "", 13, UI.MUTED, false, 8);
                    android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("⌖  ");
                    sb.append(coloredTitle(e.labels(), e.sound));
                    sb.append(" · ").append(Night.format(e.start, "HH:mm:ss"))
                        .append(" – ").append(Night.format(e.end, "HH:mm:ss"));
                    scope.setText(sb);
                    break;
                }
        }
        LinearLayout soundEpisodes = ui.card(body);
        ui.line(soundEpisodes, "Sound episodes", 18, UI.TEXT, true, 0);
        if (n.pendingMs > 0)
            ui.line(soundEpisodes, "Totals so far", 13, UI.MUTED, false, 6);
        else if (n.episodes.isEmpty() && n.reviews.stream().noneMatch(r -> r.dismissed)
            && n.segments.stream().noneMatch(s -> s.dismissed))
            ui.line(soundEpisodes,
                n.enabled == 0 ? "Sound detection was off for this session."
                               : "No nighttime sounds were flagged.",
                15, UI.MUTED, false, 8);
        for (Night.Sound sound : Night.Sound.values()) {
            long time = 0;
            int count = 0;
            for (Night.Episode e : n.episodes)
                if ((e.labels() & sound.bit) != 0) {
                    time += e.detected;
                    count++;
                }
            if (count > 0) {
                LinearLayout sumRow = ui.row();
                ui.add(soundEpisodes, sumRow, 10);
                View dot = new View(a);
                dot.setBackground(ui.bg(sound.color, 4));
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
                dotLp.rightMargin = ui.dp(8);
                sumRow.addView(dot, dotLp);
                ui.weighted(sumRow, ui.text(sound.title, 15, UI.TEXT, false));
                LinearLayout rightCol = ui.column();
                rightCol.setGravity(Gravity.END);
                TextView top = ui.text(count + (count == 1 ? " episode" : " episodes")
                        + " · ~" + Night.durationText(time),
                    14, UI.TEXT, false);
                top.setGravity(Gravity.END);
                rightCol.addView(top);
                if (n.duration > 0) {
                    TextView pct = ui.text(
                        String.format(Locale.getDefault(), "%.1f%% of recording",
                            100.0 * time / Math.max(1, n.duration)),
                        12, UI.MUTED, false);
                    pct.setGravity(Gravity.END);
                    LinearLayout.LayoutParams pctLp = new LinearLayout.LayoutParams(-2, -2);
                    pctLp.topMargin = ui.dp(2);
                    rightCol.addView(pct, pctLp);
                }
                sumRow.addView(rightCol);
            }
        }
        for (int i = 0; i < Math.min(n.episodes.size(), limit); i++)
            episode(soundEpisodes, n, n.episodes.get(i));
        if (limit < n.episodes.size())
            ui.action(soundEpisodes, "Show more episodes", () -> {
                limit += 35;
                a.render(true);
            });
        List<Night.Segment> removed = new ArrayList<>();
        for (Night.Segment s : n.segments)
            if (s.dismissed)
                removed.add(s);
        List<Night.EpisodeReview> removedEpisodes = new ArrayList<>();
        for (Night.EpisodeReview review : n.reviews)
            if (review.dismissed)
                removedEpisodes.add(review);
        if (!removed.isEmpty() || !removedEpisodes.isEmpty()) {
            View div = new View(a);
            div.setBackgroundColor(UI.SOFT);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, ui.dp(1));
            dlp.topMargin = ui.dp(8);
            dlp.bottomMargin = ui.dp(4);
            soundEpisodes.addView(div, dlp);
            ui.action(
                soundEpisodes, (dismissed ? "Hide" : "Show") + " dismissed detections ("
                    + (removed.size() + removedEpisodes.size()) + ")", () -> {
                    dismissed = !dismissed;
                    a.render(true);
                });
            if (dismissed) {
                for (Night.EpisodeReview review : removedEpisodes)
                    ui.enable(ui.action(soundEpisodes,
                        "Restore " + reviewTitle(review.labels) + " · " + Night.format(review.start, "HH:mm:ss"),
                        () -> a.work(() -> a.archive.saveReview(n.id,
                            new Night.EpisodeReview(review.sound, review.start, review.end,
                                review.labels, false)))),
                        !a.busy());
                for (Night.Segment s : removed)
                    ui.enable(
                        ui.action(soundEpisodes, "Restore " + s.titles() + " · " + Night.format(s.start, "HH:mm:ss"),
                            () -> a.work(() -> a.archive.edit(n.id, s.id, s.labels, false))),
                        !a.busy());
            }
        }
    }
    static boolean hasCheck(Night n) {
        return n.rating != 0 || n.tags != 0 || !n.note.isEmpty();
    }
    private void levelRow(LinearLayout parent, String leftLabel, String leftVal,
                          String rightLabel, String rightVal, int topDp) {
        LinearLayout row = ui.row();
        ui.add(parent, row, topDp);
        levelCell(row, leftLabel, leftVal, 12);
        levelCell(row, rightLabel, rightVal, 0);
    }
    private void levelCell(LinearLayout row, String label, String value, int rightMarginDp) {
        LinearLayout cell = ui.row();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (rightMarginDp > 0)
            lp.rightMargin = ui.dp(rightMarginDp);
        row.addView(cell, lp);
        ui.weighted(cell, ui.text(label, 14, UI.MUTED, false));
        TextView val = ui.text(value, 14, UI.TEXT, false);
        val.setGravity(Gravity.END);
        cell.addView(val);
    }
    private void metric(LinearLayout row, String label, String value, int color) {
        LinearLayout c = ui.column();
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.pad(c, 10, 12);
        c.setBackground(ui.bg(0x440d101c, 16));
        ui.weighted(row, c);
        ui.center(c, value, 20, color, true, 0);
        ui.center(c, label, 12, UI.MUTED, false, 5);
    }
    private void ratingMetric(LinearLayout row, Night n) {
        LinearLayout c = ui.column();
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.pad(c, 10, 12);
        c.setBackground(ui.bg(0x440d101c, 16));
        ui.weighted(row, c);
        String value = n.rating > 0 ? "" + n.rating : "Add";
        int color = n.rating > 0 ? UI.ratingColor(n.rating) : UI.ACCENT;
        ui.center(c, value, 20, color, true, 0);
        FrameLayout labelBox = new FrameLayout(this.a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = ui.dp(5);
        c.addView(labelBox, lp);
        TextView labelView = ui.text("Rating", 12, UI.ACCENT, false);
        labelView.setGravity(Gravity.CENTER);
        ui.pad(labelView, 14, 0);
        labelBox.addView(labelView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        UI.Glyph pencil = new UI.Glyph(a, "Pencil", UI.ACCENT);
        FrameLayout.LayoutParams penLp = new FrameLayout.LayoutParams(ui.dp(11), ui.dp(11),
            Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        labelBox.addView(pencil, penLp);
        c.setContentDescription(n.rating > 0 ? "Edit sleep rating, " + n.rating + " out of 5" : "Add sleep rating");
        c.setFocusable(true);
        c.setClickable(true);
        c.setOnClickListener(v -> checkIn(n));
        ui.enable(c, !a.busy());
    }
    private static String compactDates(long startMs, long endMs) {
        java.time.ZonedDateTime start = Night.local(startMs);
        java.time.ZonedDateTime end = Night.local(endMs);
        if (start.toLocalDate().equals(end.toLocalDate()))
            return Night.format(startMs, "EEE, MMM d, yyyy");
        if (start.getYear() == end.getYear())
            return Night.format(startMs, "EEE, MMM d") + " – " + Night.format(endMs, "EEE, MMM d") + ", " + end.getYear();
        return Night.format(startMs, "EEE, MMM d, yyyy") + " – " + Night.format(endMs, "EEE, MMM d, yyyy");
    }
    private void interruptions(Night n) {
        LinearLayout rows = ui.column();
        ui.pad(rows, 16, 8);
        for (Night.Gap gap : n.gaps) {
            ui.line(rows, gap.reason, 16, UI.TEXT, true, 4);
            String start = Night.format(gap.start, "MMM d · HH:mm:ss");
            if (gap.end > 0) {
                long duration = Math.max(0, gap.end - gap.start);
                ui.line(rows, start + " – " + Night.format(gap.end, "MMM d · HH:mm:ss"),
                    14, UI.MUTED, false, 3);
                ui.line(rows, "Duration · " + Night.durationText(duration), 14, UI.MUTED, false, 8);
            } else {
                ui.line(rows, start, 14, UI.MUTED, false, 3);
                ui.line(rows, "End time and duration unavailable", 14, UI.MUTED, false, 8);
            }
        }
        ScrollView scroll = new ScrollView(a);
        scroll.addView(rows);
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Interruptions").setView(scroll)
            .setPositiveButton("Done", null).create();
        dialog.show();
        ui.styleDialog(dialog);
    }
    private void checkIn(Night n) {
        LinearLayout form = ui.column();
        ui.pad(form, 20, 12);
        ui.line(form, "How rested do you feel?", 15, UI.TEXT, true, 0);
        LinearLayout choices = ui.row();
        ui.add(form, choices, 10);
        int[] rating = {n.rating};
        Button[] buttons = new Button[6];
        for (int i = 0; i <= 5; i++) {
            final int value = i;
            buttons[i] = ui.button(i == 0 ? "Skip" : "" + i, false, () -> {
                rating[0] = value;
                for (int j = 0; j < 6; j++) buttons[j].setTextColor(j == value ? UI.TEXT : UI.MUTED);
                for (int j = 0; j < 6; j++)
                    buttons[j].setBackground(ui.bg(j == value ? 0xff4c5275 : UI.CARD, 8));
            });
            buttons[i].setPadding(0, 0, 0, 0);
            ui.weighted(choices, buttons[i]);
        }
        buttons[n.rating].performClick();
        ui.line(form, "1 · Not rested      5 · Very rested", 12, UI.MUTED, false, 8);
        ui.line(form, "Notes", 14, UI.MUTED, true, 18);
        EditText notes = new EditText(a);
        notes.setHint("Add a note");
        notes.setText(n.note);
        notes.setTextSize(15);
        notes.setTextColor(UI.TEXT);
        notes.setHintTextColor(UI.MUTED);
        notes.setBackground(ui.bg(UI.CARD, 12));
        ui.pad(notes, 12, 10);
        notes.setGravity(Gravity.TOP | Gravity.START);
        notes.setMinLines(2);
        notes.setMaxLines(3);
        notes.setVerticalScrollBarEnabled(true);
        ui.add(form, notes, 8);
        ui.line(form, "Tags", 14, UI.MUTED, true, 18);
        boolean[] tags = new boolean[Night.TAGS.length];
        ViewGroup chipFlow = tagFlowLayout();
        ui.add(form, chipFlow, 8);
        for (int index : Night.TAG_ORDER) {
            tags[index] = (n.tags & (1 << index)) != 0;
            chipFlow.addView(tagChip(Night.TAGS[index], tags[index], on -> tags[index] = on));
        }
        ScrollView sc = new ScrollView(a);
        sc.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(a)
            .setTitle("Sleep rating")
            .setView(sc)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save",
                (d, w) -> {
                    int mask = 0;
                    for (int i = 0; i < tags.length; i++)
                        if (tags[i])
                            mask |= 1 << i;
                    final int saved = mask;
                    String note = notes.getText().toString().trim();
                    a.work(() -> a.archive.checkIn(n.id, rating[0], saved, note));
                })
            .create();
        dialog.show();
        ui.styleDialog(dialog);
    }
    private ViewGroup tagFlowLayout() {
        final int gap = ui.dp(8);
        return new ViewGroup(a) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? Integer.MAX_VALUE : MeasureSpec.getSize(widthMeasureSpec);
                int x = 0, y = 0, rowHeight = 0;
                int childWidthSpec = MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST);
                int childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    child.measure(childWidthSpec, childHeightSpec);
                    int cw = child.getMeasuredWidth(), ch = child.getMeasuredHeight();
                    if (x > 0 && x + cw > maxWidth) {
                        x = 0;
                        y += rowHeight + gap;
                        rowHeight = 0;
                    }
                    x += cw + gap;
                    rowHeight = Math.max(rowHeight, ch);
                }
                setMeasuredDimension(resolveSize(maxWidth, widthMeasureSpec),
                    resolveSize(y + rowHeight, heightMeasureSpec));
            }
            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                int maxWidth = r - l, x = 0, y = 0, rowHeight = 0;
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    int cw = child.getMeasuredWidth(), ch = child.getMeasuredHeight();
                    if (x > 0 && x + cw > maxWidth) {
                        x = 0;
                        y += rowHeight + gap;
                        rowHeight = 0;
                    }
                    child.layout(x, y, x + cw, y + ch);
                    x += cw + gap;
                    rowHeight = Math.max(rowHeight, ch);
                }
            }
        };
    }
    private TextView tagChip(String title, boolean initial, java.util.function.Consumer<Boolean> onChange) {
        final boolean[] selected = {initial};
        TextView chip = ui.text(title, 13, UI.TEXT, false);
        ui.pad(chip, 12, 8);
        Runnable style = () -> {
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(ui.dp(18));
            bg.setColor(selected[0] ? UI.ACCENT : UI.CARD);
            bg.setStroke(ui.dp(1), selected[0] ? UI.ACCENT : 0x33c4ccff);
            chip.setBackground(bg);
            chip.setTextColor(selected[0] ? UI.BG : UI.TEXT);
        };
        style.run();
        chip.setFocusable(true);
        chip.setClickable(true);
        chip.setOnClickListener(v -> {
            selected[0] = !selected[0];
            style.run();
            onChange.accept(selected[0]);
        });
        return chip;
    }
    private static String peak(List<Night.Segment> segs) {
        double peak = segs.stream().mapToDouble(s -> s.peak).max().orElse(0);
        return UI.db(Night.db(peak * peak));
    }
    private void episode(LinearLayout body, Night n, Night.Episode e) {
        String key = episodeKey(e);
        boolean open = expanded.contains(key);
        int labels = e.labels();
        Night.Sound colorSound = firstSound(labels, e.sound);
        LinearLayout c = ui.column();
        ui.pad(c, 0, 8);
        if (body.getChildCount() > 1) {
            View separator = new View(a);
            separator.setBackgroundColor(UI.SOFT);
            LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1, ui.dp(1));
            line.topMargin = ui.dp(4);
            line.bottomMargin = ui.dp(4);
            c.addView(separator, line);
        }
        ui.add(body, c, 0);
        File episode = episodeAudio.get(key);
        boolean available = e.clips.stream().anyMatch(s -> a.archive.audio(n.id, s.id).isFile());
        boolean epPlaying = episode != null && episode.equals(a.playing) && a.player != null && a.player.isPlaying();
        LinearLayout headRow = ui.row();
        c.addView(headRow);
        if (available) {
            FrameLayout playBtn = ui.iconButton(epPlaying ? "Stop" : "Play", UI.BG,
                epPlaying ? UI.MINT : UI.ACCENT,
                epPlaying ? "Stop episode" : "Play " + e.title() + " episode", () -> {
                    if (epPlaying) {
                        a.stopPlayer();
                        episodeStartFractions.remove(key);
                        a.render(true);
                    } else {
                        expanded.clear();
                        expanded.add(key);
                        highlightedEpisodeKey = key;
                        if (episode != null && episode.isFile()) {
                            Double start = episodeStartFractions.get(key);
                            a.play(episode, start == null ? 0.0 : start, true);
                        } else
                            a.playEpisode(n, e);
                    }
                });
            android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
            circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            circle.setColor(epPlaying ? UI.MINT : UI.ACCENT);
            playBtn.setBackground(circle);
            ui.enable(playBtn, !RecordingService.active && !a.busy());
            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
            pbLp.rightMargin = ui.dp(10);
            headRow.addView(playBtn, pbLp);
        }
        LinearLayout head = ui.column();
        ui.weighted(headRow, head);
        TextView titleView = ui.line(head, "", 16, colorSound.color, true, 0);
        titleView.setText(coloredTitle(labels, e.sound));
        ui.line(head, Night.format(e.start, "HH:mm:ss") + " · ~" + Night.durationText(e.end - e.start),
            13, UI.MUTED, false, 3);
        FrameLayout more = new FrameLayout(a);
        more.setContentDescription("Episode options");
        more.setFocusable(true);
        more.setClickable(true);
        android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
        ring.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        ring.setStroke(ui.dp(1), UI.ACCENT);
        more.setBackground(ring);
        more.addView(new UI.Glyph(a, "More", UI.ACCENT),
            new FrameLayout.LayoutParams(ui.dp(16), ui.dp(16), Gravity.CENTER));
        ui.enable(more, !a.busy());
        more.setOnClickListener(v -> showEpisodeMenu(v, n, e, key));
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
        moreLp.rightMargin = ui.dp(6);
        headRow.addView(more, moreLp);
        TextView chevron = ui.text(open ? "⌃" : "⌄", 16, UI.ACCENT, true);
        ui.pad(chevron, 6, 4);
        headRow.addView(chevron);
        headRow.setFocusable(true);
        headRow.setOnClickListener(v -> {
            if (expanded.remove(key)) {
                if (key.equals(highlightedEpisodeKey))
                    highlightedEpisodeKey = null;
                if (epPlaying)
                    a.stopPlayer();
            } else {
                expanded.clear();
                expanded.add(key);
                highlightedEpisodeKey = key;
            }
            a.render(true);
        });
        if (!open)
            return;
        if (episode == null && available && !a.busy())
            c.post(() -> {
                if (expanded.contains(key) && !a.busy())
                    a.prepareEpisodeAudio(n, e);
            });
        if (available) {
            if (episode != null && episode.isFile()) {
                wave = new Signal(episode, key);
                ui.add(c, wave, 8);
                wave.setLayoutParams(new LinearLayout.LayoutParams(-1, ui.dp(64)));
            } else {
                TextView preparing = ui.text("Preparing audio…", 13, UI.MUTED, false);
                preparing.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams prepLp = new LinearLayout.LayoutParams(-1, ui.dp(64));
                prepLp.topMargin = ui.dp(8);
                c.addView(preparing, prepLp);
            }
        } else {
            ui.line(c, "Audio unavailable", 13, UI.MUTED, false, 8);
        }
        double avg = Night.averageLevel(e.clips);
        List<Night.Segment> nearby = new ArrayList<>();
        for (Night.Segment s : n.segments)
            if ((s.start >= e.start - 60000 && s.start < e.start
                    || s.start >= e.end && s.start < e.end + 60000)
                && e.clips.stream().noneMatch(clip -> clip.start == s.start))
                nearby.add(s);
        if (!nearby.isEmpty()) {
            long delta = Math.round(avg - Night.percentile(nearby, .1));
            String deltaText = delta == 0 ? "Same level as nearby background"
                : Math.abs(delta) + " dB " + (delta > 0 ? "above" : "below") + " nearby background";
            ui.line(c, deltaText, 13, UI.MUTED, false, 6);
        }
    }
    private static String episodeKey(Night.Episode e) {
        return e.review == null ? e.sound.ordinal() + ":" + e.start : e.review.id();
    }
    private Night.EpisodeReview review(Night.Episode episode) {
        return episode.review == null
            ? new Night.EpisodeReview(episode.sound, episode.start, episode.end, episode.sound.bit, false)
            : episode.review;
    }
    private void reviewLabels(Night n, Night.Episode episode) {
        Night.EpisodeReview current = review(episode);
        String[] names = new String[Night.Sound.values().length];
        boolean[] checked = new boolean[names.length];
        for (Night.Sound sound : Night.Sound.values()) {
            names[sound.ordinal()] = sound.title;
            checked[sound.ordinal()] = (current.labels & sound.bit) != 0;
        }
        AlertDialog dialog = new AlertDialog.Builder(a)
                                 .setTitle("Edit episode labels")
                                 .setMultiChoiceItems(names, checked, (d, i, on) -> checked[i] = on)
                                 .setNegativeButton("Cancel", null)
                                 .setPositiveButton("Save", null)
                                 .create();
        dialog.show();
        ui.styleDialog(dialog);
        dialog.getButton(-1).setOnClickListener(v -> {
            int labels = 0;
            for (Night.Sound sound : Night.Sound.values())
                if (checked[sound.ordinal()])
                    labels |= sound.bit;
            if (labels == 0) {
                Toast.makeText(a, "Select at least one sound label.", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            final int savedLabels = labels;
            a.work(() -> a.archive.saveReview(n.id,
                new Night.EpisodeReview(current.sound, current.start, current.end, savedLabels, false)));
        });
    }
    private static CharSequence coloredTitle(int labels, Night.Sound fallback) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (Night.Sound sound : Night.Sound.values()) {
            if ((labels & sound.bit) == 0)
                continue;
            if (sb.length() > 0) {
                int sepStart = sb.length();
                sb.append(" · ");
                sb.setSpan(new android.text.style.ForegroundColorSpan(UI.MUTED), sepStart, sb.length(), 0);
            }
            int start = sb.length();
            sb.append(sound.title);
            sb.setSpan(new android.text.style.ForegroundColorSpan(sound.color), start, sb.length(), 0);
        }
        if (sb.length() == 0) {
            sb.append(fallback.title);
            sb.setSpan(new android.text.style.ForegroundColorSpan(fallback.color), 0, sb.length(), 0);
        }
        return sb;
    }
    private static Night.Sound firstSound(int labels, Night.Sound fallback) {
        for (Night.Sound sound : Night.Sound.values())
            if ((labels & sound.bit) != 0)
                return sound;
        return fallback;
    }
    private static String reviewTitle(int labels) {
        List<String> names = new ArrayList<>();
        for (Night.Sound sound : Night.Sound.values())
            if ((labels & sound.bit) != 0)
                names.add(sound.title);
        return String.join(" · ", names);
    }
    private void showEpisodeMenu(View anchor, Night n, Night.Episode e, String key) {
        LinearLayout panel = ui.column();
        android.graphics.drawable.GradientDrawable bg = ui.bg(UI.CARD, 14);
        bg.setStroke(ui.dp(1), UI.SOFT);
        panel.setBackground(bg);
        panel.setElevation(ui.dp(8));
        ui.pad(panel, 4, 6);
        PopupWindow popup = new PopupWindow(panel, ui.dp(200), -2, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        addMenuItem(panel, "Edit labels", UI.TEXT, () -> {
            popup.dismiss();
            reviewLabels(n, e);
        });
        View div = new View(a);
        div.setBackgroundColor(UI.SOFT);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, ui.dp(1));
        dlp.topMargin = ui.dp(4);
        dlp.bottomMargin = ui.dp(4);
        panel.addView(div, dlp);
        addMenuItem(panel, "Dismiss episode", UI.RED, () -> {
            popup.dismiss();
            Night.EpisodeReview review = review(e);
            a.stopPlayer();
            a.work(() -> a.archive.saveReview(n.id,
                new Night.EpisodeReview(review.sound, review.start, review.end, review.labels, true)));
        });
        panel.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(200), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int panelHeight = panel.getMeasuredHeight();
        int[] loc = new int[2];
        anchor.getLocationInWindow(loc);
        int windowHeight = a.getWindow().getDecorView().getHeight();
        boolean showAbove = loc[1] + anchor.getHeight() + panelHeight + ui.dp(24) > windowHeight;
        int yOffset = showAbove ? -(anchor.getHeight() + panelHeight + ui.dp(4)) : ui.dp(4);
        popup.showAsDropDown(anchor, -ui.dp(168), yOffset);
    }
    private void addMenuItem(LinearLayout parent, String title, int color, Runnable action) {
        TextView item = ui.text(title, 15, color, false);
        ui.pad(item, 14, 11);
        item.setMinimumHeight(ui.dp(44));
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setFocusable(true);
        item.setOnClickListener(v -> action.run());
        parent.addView(item, new LinearLayout.LayoutParams(-1, -2));
    }
    private final class FullWaveform extends View {
        final Night n;
        final File file;
        final float[] peaks = new float[112];
        final Paint p = new Paint(1);
        float preview = -1;
        FullWaveform(Night n, File file) {
            super(a);
            this.n = n;
            this.file = file;
            setContentDescription("Full recording waveform. Drag to seek.");
            setFocusable(true);
            long total = 0;
            for (Night.Segment s : n.segments)
                if (s.length > 0)
                    total += s.length;
            if (total > 0) {
                long offset = 0;
                for (Night.Segment s : n.segments) {
                    if (s.length <= 0)
                        continue;
                    int first = (int) Math.min(peaks.length - 1, offset * peaks.length / total);
                    offset += s.length;
                    int end = (int) Math.min(peaks.length, (offset * peaks.length + total - 1) / total);
                    for (int i = first; i < Math.max(first + 1, end); i++)
                        peaks[i] = Math.max(peaks[i], (float) s.peak);
                }
                float max = .001f;
                for (float peak : peaks)
                    max = Math.max(max, peak);
                for (int i = 0; i < peaks.length; i++)
                    peaks[i] /= max;
            }
        }
        boolean dragging() {
            return preview >= 0;
        }
        @Override
        protected void onDraw(Canvas c) {
            float fraction = preview >= 0 ? preview
                : file.equals(a.playing) && a.player != null
                ? a.player.getCurrentPosition() / (float) Math.max(1, a.player.getDuration())
                : (float) fullStartFraction;
            float w = getWidth() / (float) peaks.length, mid = ui.dp(26);
            for (int i = 0; i < peaks.length; i++) {
                float h = Math.max(1, peaks[i] * ui.dp(22));
                p.setColor(i < peaks.length * fraction ? UI.MINT : UI.ACCENT);
                c.drawRect(w * i, mid - h, w * i + Math.max(1, w * .65f), mid + h, p);
            }
            drawEpisodeMarkers(c, n, getWidth(), getHeight(), ui.dp(56), p);
        }
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (RecordingService.active)
                return false;
            preview = Math.min(.999f, Math.max(0, ev.getX() / Math.max(1, getWidth())));
            if (fullTime != null)
                fullTime.setText(Night.format(n.start + Math.round(n.duration * preview), "HH:mm:ss"));
            if (ev.getAction() == MotionEvent.ACTION_DOWN)
                getParent().requestDisallowInterceptTouchEvent(true);
            if (ev.getAction() == MotionEvent.ACTION_UP) {
                getParent().requestDisallowInterceptTouchEvent(false);
                if (file.equals(a.playing) && a.player != null)
                    a.play(file, preview, false);
                else
                    fullStartFraction = preview;
                preview = -1;
                performClick();
            }
            if (ev.getAction() == MotionEvent.ACTION_CANCEL)
                preview = -1;
            invalidate();
            return true;
        }
        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
    }
    private final class Timeline extends View {
        final Night n;
        final Paint p = new Paint(1);
        Timeline(Night n) {
            super(a);
            this.n = n;
            setContentDescription("Recording level and sound episode timeline");
        }
        @Override
        protected void onDraw(Canvas c) {
            double scale = getWidth() / (double) Math.max(1, n.end - n.start);
            float bottom = ui.dp(48);
            p.setColor(UI.MUTED);
            for (Night.Segment s : n.segments) {
                float x = (float) ((s.start - n.start) * scale);
                float h = (float) Math.max(0, Math.min(1, 1 + Night.db(s.power) / 90)) * ui.dp(40);
                c.drawRect(x, bottom - h, x + Math.max(1, (float) (s.length * scale)), bottom, p);
            }
            drawEpisodeMarkers(c, n, getWidth(), getHeight(), ui.dp(52), p);
        }
    }
    private void drawEpisodeMarkers(Canvas c, Night n, int width, int height, float baseY, Paint p) {
        double scale = width / (double) Math.max(1, n.end - n.start);
        for (Night.Episode e : n.episodes) {
            float x = (float) ((e.start - n.start) * scale);
            float w = Math.max(ui.dp(3), (float) ((e.end - e.start) * scale));
            if (episodeKey(e).equals(highlightedEpisodeKey)) {
                int color = firstSound(e.labels(), e.sound).color;
                p.setColor((color & 0x00ffffff) | 0x55000000);
                c.drawRoundRect(x - ui.dp(2), 0, x + w + ui.dp(2), height, ui.dp(4), ui.dp(4), p);
            }
            int labels = e.labels();
            for (Night.Sound sound : Night.Sound.values()) {
                if ((labels & sound.bit) == 0)
                    continue;
                float y = baseY + ui.dp(9 * sound.ordinal());
                p.setColor(sound.color);
                c.drawRect(x, y, x + w, y + ui.dp(6), p);
            }
        }
    }
    final class Signal extends View {
        final File file;
        final String episodeKey;
        volatile boolean unavailable;
        volatile boolean loading;
        volatile float[] peaks = new float[112];
        final Paint p = new Paint(1);
        float preview = -1;
        Signal(File file, String episodeKey) {
            super(a);
            this.file = file;
            this.episodeKey = episodeKey;
            setContentDescription("Audio waveform loading. Drag to seek.");
            setFocusable(true);
            float[] cached = waveformCache.get(file.getAbsolutePath());
            if (cached != null) {
                peaks = cached;
                setContentDescription("Audio waveform. Drag to seek.");
            } else {
                loading = true;
                new Thread(() -> {
                    try {
                        float[] measured = WaveFile.peaks(file, peaks.length);
                        post(() -> {
                            waveformCache.put(file.getAbsolutePath(), measured);
                            peaks = measured;
                            loading = false;
                            setContentDescription("Audio waveform. Drag to seek.");
                            invalidate();
                        });
                    } catch (IOException e) {
                        post(() -> {
                            unavailable = true;
                            loading = false;
                            setContentDescription("Waveform unavailable");
                            invalidate();
                        });
                    }
                }, "Sleep waveform").start();
            }
        }
        @Override
        protected void onDraw(Canvas c) {
            if (unavailable) {
                p.setColor(UI.MUTED);
                p.setTextSize(ui.dp(13));
                c.drawText("Waveform unavailable", 0, getHeight() / 2f, p);
                return;
            }
            if (loading) {
                p.setColor(UI.MUTED);
                p.setTextSize(ui.dp(13));
                c.drawText("Preparing waveform…", 0, getHeight() / 2f, p);
                return;
            }
            Double savedStart = episodeStartFractions.get(episodeKey);
            float fraction = preview >= 0 ? preview
                : file.equals(a.playing) && a.player != null
                ? a.player.getCurrentPosition() / (float) Math.max(1, a.player.getDuration())
                : savedStart == null ? 0f : savedStart.floatValue();
            float w = getWidth() / (float) peaks.length, mid = getHeight() / 2f;
            for (int i = 0; i < peaks.length; i++) {
                float h = Math.max(1, peaks[i] * (mid - ui.dp(6)));
                p.setColor(i < peaks.length * fraction ? UI.MINT : UI.ACCENT);
                c.drawRect(w * i, mid - h, w * i + Math.max(1, w * .65f), mid + h, p);
            }
        }
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (RecordingService.active)
                return false;
            preview = Math.min(.999f, Math.max(0, ev.getX() / getWidth()));
            if (ev.getAction() == MotionEvent.ACTION_DOWN)
                getParent().requestDisallowInterceptTouchEvent(true);
            if (ev.getAction() == MotionEvent.ACTION_UP) {
                getParent().requestDisallowInterceptTouchEvent(false);
                if (file.equals(a.playing) && a.player != null)
                    a.play(file, preview, false);
                else
                    episodeStartFractions.put(episodeKey, (double) preview);
                preview = -1;
                performClick();
            }
            if (ev.getAction() == MotionEvent.ACTION_CANCEL)
                preview = -1;
            invalidate();
            return true;
        }
        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
    }
}
