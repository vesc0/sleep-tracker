package com.vesco.sleeptracker;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.util.*;

final class Preferences {
    final MainActivity a;
    final UI ui;
    final SharedPreferences p;
    int clearDays = 30;
    Preferences(MainActivity a) {
        this.a = a;
        ui = a.ui;
        p = a.prefs;
    }
    private static String soundsSummary(int mask) {
        Night.Sound[] sounds = Night.Sound.values();
        List<String> enabled = new ArrayList<>();
        for (Night.Sound s : sounds)
            if ((mask & s.bit) != 0)
                enabled.add(s.title);
        if (enabled.isEmpty())
            return "Off";
        if (enabled.size() == sounds.length)
            return "All";
        return String.join(", ", enabled);
    }
    private void chooseSounds(SharedPreferences p) {
        Night.Sound[] sounds = Night.Sound.values();
        String[] names = new String[sounds.length];
        boolean[] checked = new boolean[sounds.length];
        int mask = p.getInt("sounds", 7);
        for (int i = 0; i < sounds.length; i++) {
            names[i] = sounds[i].title;
            checked[i] = (mask & sounds[i].bit) != 0;
        }
        AlertDialog dialog = new AlertDialog.Builder(a)
            .setTitle("Sounds to detect")
            .setMultiChoiceItems(names, checked, (d, which, isChecked) -> checked[which] = isChecked)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Done", (d, w) -> {
                int next = 0;
                for (int i = 0; i < sounds.length; i++)
                    if (checked[i])
                        next |= sounds[i].bit;
                p.edit().putInt("sounds", next).apply();
                a.render(true);
            })
            .create();
        dialog.show();
        ui.styleDialog(dialog);
    }
    private Night.Quality recordingQuality() {
        try {
            return Night.Quality.preference(p);
        } catch (IllegalStateException e) {
            p.edit().putString("recordingQuality", Night.Quality.STANDARD.name()).remove("high").apply();
            Tracker.error(e);
            return Night.Quality.STANDARD;
        }
    }

    void show(LinearLayout body) {
        LinearLayout c = section(body, "Sleep schedule");
        boolean goal = p.getBoolean("goal", false);
        ui.toggle(c, "Bedtime goal", goal, on -> {
            p.edit().putBoolean("goal", on).apply();
            a.render(true);
        });
        if (goal) {
            divider(c);
            LinearLayout times = ui.row();
            times.setMinimumHeight(ui.dp(48));
            ui.add(c, times, 0);
            times.addView(goalPicker("Bedtime", goalTime(true), true));
            times.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
            times.addView(goalPicker("Wake up", goalTime(false), false));
        }
        c = section(body, "Bedtime reminder");
        boolean remind = p.getBoolean("remind", false);
        ui.toggle(c, "Remind me", remind, on -> {
            if (on && Build.VERSION.SDK_INT >= 33
                && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED)
                a.requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 11);
            else
                reminderPermission(on);
        });
        if (remind) {
            int minutes = p.getInt("remindTime", 1350);
            ui.rowAction(c, "Time", UI.clock(minutes), () -> ui.timePicker(minutes, m -> {
                p.edit().putInt("remindTime", m).apply();
                Reminders.schedule(a);
                a.render(true);
            }));
            divider(c);
            LinearLayout week = ui.row();
            ui.add(c, week, 0);
            int mask = p.getInt("remindDays", 127);
            for (int i = 0; i < 7; i++) {
                final int bit = 1 << i;
                boolean on = (mask & bit) != 0;
                DayOfWeek day = DayOfWeek.of(i + 1);
                Button b = ui.button(day.getDisplayName(TextStyle.NARROW, Locale.getDefault()), false, () -> {
                    if (mask == bit)
                        return;
                    p.edit().putInt("remindDays", mask ^ bit).apply();
                    Reminders.schedule(a);
                    a.render(true);
                });
                b.setPadding(0, 0, 0, 0);
                b.setSelected(on);
                b.setTextColor(on ? UI.BG : UI.MUTED);
                b.setBackground(ui.bg(on ? UI.ACCENT : UI.CARD, 20));
                b.setContentDescription(
                    day.getDisplayName(TextStyle.FULL, Locale.getDefault()) + (on ? ", selected" : ""));
                ui.weighted(week, b);
            }
        }
        c = section(body, "Recording");
        int soundsMask = p.getInt("sounds", 7);
        ui.rowAction(c, "Sounds to detect", soundsSummary(soundsMask), () -> chooseSounds(p));
        divider(c);
        ui.toggle(c, "Resume after interruptions", p.getBoolean("resume", true),
            on -> p.edit().putBoolean("resume", on).apply());
        divider(c);
        Night.Quality selectedQuality = recordingQuality();
        Night.Quality[] qualities = Night.Quality.values();
        String[] qualityNames = Arrays.stream(qualities).map(q -> q.title).toArray(String[]::new);
        ui.rowAction(c, "Audio quality", selectedQuality.title,
            () -> ui.chooser("Audio quality", qualityNames, selectedQuality.ordinal(), i -> {
                p.edit().putString("recordingQuality", qualities[i].name()).remove("high").apply();
                a.render(true);
            }));
        divider(c);
        boolean full = p.getBoolean("full", false);
        ui.toggle(c, "Keep full recording", full, on -> {
            p.edit().putBoolean("full", on).apply();
            a.render(true);
        });
        ui.line(c,
            full ? "New sessions keep the full recording and detected clips. Full audio uses about "
                    + selectedQuality.megabytesPerHour() + " MB per hour, plus clip storage."
                 : "New sessions keep only detected clips after analysis.",
            13, UI.MUTED, false, 8);
        c = section(body, "Storage");
        LinearLayout storage = ui.row();
        storage.setMinimumHeight(ui.dp(48));
        ui.weighted(storage, ui.text("Recording storage", 16, UI.TEXT, false));
        storage.addView(ui.text(android.text.format.Formatter.formatFileSize(a, Tracker.audioBytes),
            16, UI.MUTED, false));
        ui.add(c, storage, 0);
        divider(c);
        String[] duration = {"Until deleted", "7 days", "30 days"};
        int[] limits = {0, 7, 30};
        int kept = p.getInt("retention", 0), index = kept == 7 ? 1 : kept == 30 ? 2 : 0;
        ui.enable(ui.rowAction(c, "Keep audio", duration[index],
                      () -> ui.chooser("Clip retention", duration, index, i -> {
                          p.edit().putInt("retention", limits[i]).apply();
                          a.work(() -> Tracker.retention(a.archive));
                      })), !a.busy());
        divider(c);
        String[] clears = {"Older than 7 days", "Older than 30 days", "All ages"};
        int[] clearValues = {7, 30, 0};
        int ci = clearDays == 7 ? 0 : clearDays == 30 ? 1 : 2;
        ui.enable(ui.rowAction(c, "Clear recordings…", "", () -> ui.chooser("Recording age", clears, ci, i -> {
            clearDays = clearValues[i];
            ui.confirm(clearDays == 0 ? "Delete all full recordings?"
                                      : "Delete full recordings older than " + clearDays + " days?",
                "Full recordings will be permanently removed. Episode clips, session details, and Trends stay available.",
                "Delete audio", true, () -> {
                    a.stopPlayer();
                    a.work(() -> Tracker.audioBytes = a.archive.manageAudio(clearDays));
                });
        })), !a.busy());
        ui.line(c, "Audio awaiting analysis stays available until analysis finishes.", 13, UI.MUTED, false, 9);
        c = section(body, "Export data");
        List<Night> real = new ArrayList<>();
        for (Night n : a.nights)
            if (!n.sample)
                real.add(n);
        String[] names = new String[real.size() + 1];
        names[0] = "All sessions";
        int chosen = 0;
        for (int i = 0; i < real.size(); i++) {
            Night n = real.get(i);
            names[i + 1] = Night.format(n.start, "MMM d, yyyy · HH:mm");
            if (n.id.equals(a.exportId))
                chosen = i + 1;
        }
        final int selection = chosen;
        if (chosen == 0)
            a.exportId = null;
        ui.enable(ui.rowAction(c, "Sessions", names[chosen], () -> ui.chooser("Sessions", names, selection, i -> {
            a.exportId = i == 0 ? null : real.get(i - 1).id;
            a.render(true);
        })), !a.busy() && !real.isEmpty());
        divider(c);
        ui.toggle(c, "Include available audio", a.includeAudio, on -> a.includeAudio = on);
        divider(c);
        ui.enable(ui.rowAction(c, "Export to Files…", "", () -> {
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/zip");
            create.putExtra(Intent.EXTRA_TITLE, "Sleep-tracker-" + java.time.LocalDate.now() + ".zip");
            a.startActivityForResult(create, 50);
        }), !a.busy() && !real.isEmpty());
        c = section(body, "About");
        ui.rowAction(c, "How Sleep Tracker works", "", a::openHowItWorks);
        divider(c);
        ui.rowAction(c, "About", "",
            () -> {
                AlertDialog dialog = new AlertDialog.Builder(a)
                    .setTitle("Sleep Tracker")
                    .setMessage("Version " + BuildConfig.VERSION_NAME + " · Build " + BuildConfig.VERSION_CODE
                        + ("\n\nAndroid release\nWake-up alarms, grouped sound episodes, on-device sound "
                            + "detection, sleep trends, bedtime reminders, interruption recovery, AAC and "
                            + "PCM recording quality, audio retention, and session exports."))
                    .setPositiveButton("Done", null)
                    .setNeutralButton("Send feedback",
                        (d, w) -> {
                            try {
                                a.startActivity(new Intent(Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/vesc0/sleep-tracker/issues")));
                            } catch (ActivityNotFoundException e) {
                                ui.info("Feedback", "github.com/vesc0/sleep-tracker/issues");
                            }
                        })
                    .create();
                dialog.show();
                ui.styleDialog(dialog);
            });
    }
    void showHowItWorks(LinearLayout body) {
        LinearLayout c = section(body, "Recording");
        guideRow(c, UI.ACCENT, "Sleep duration",
            "Counts the total time your phone was actively recording overnight, excluding any microphone gaps.");
        divider(c);
        bulletRow(c, 0xffffa65e, "Interruptions & auto-resume", new String[] {
            "Calls or other apps can temporarily pause microphone recording.",
            "With Resume after interruptions on, recording continues automatically once the mic is free.",
            "If recording stays paused, open Sleep Tracker and tap Resume listening."
        });
        divider(c);
        guideRow(c, 0xffffb347, "Live notification & wake-up alarm",
            "While tracking, your Lock Screen shows elapsed time in bed alongside your wake-up alarm when one is set.");

        c = section(body, "Sound detection");
        guideRow(c, 0xff68debf, "On-device analysis",
            "Audio is analyzed privately on your phone after you end a session. Quiet room stretches are skipped automatically to finish faster. Keep the app open while it finishes, or resume anytime from History.");
        divider(c);
        soundLegendRow(c, Night.Sound.SNORING.color, "Snoring",
            "Rhythmic snoring sounds grouped across short pauses.");
        divider(c);
        soundLegendRow(c, Night.Sound.SPEECH.color, "Sleep talking",
            "Speech and whispering (may also pick up another person or a TV).");
        divider(c);
        soundLegendRow(c, Night.Sound.COUGH.color, "Coughing",
            "Individual coughs and short cough clusters.");
        divider(c);
        bulletRow(c, UI.ACCENT, "Episodes", new String[] {
            "Only sounds you enabled in Settings are saved.",
            "Nearby detections of the same sound are grouped into one episode you can play, relabel, or dismiss."
        });

        c = section(body, "Reading your results");
        guideRow(c, UI.ACCENT, "Recording levels",
            "Shows how quiet or loud your room was overnight (closer to 0 dBFS is louder). Place your phone in the same spot each night for consistent comparisons.");
        divider(c);
        bulletRow(c, 0xff7a6bff, "Trends & check-ins", new String[] {
            "Compare tags shows how your sleep differs on nights with vs. without a tag.",
            "Rested rating averages only the nights you rated."
        });

        c = section(body, "Privacy & storage");
        bulletRow(c, 0xff5ca9ff, "Everything stays on your phone", new String[] {
            "Audio never leaves your device and is excluded from cloud backups.",
            "Turn on Keep full recording before a session to save the whole night.",
            "Clearing old audio frees storage while keeping your History, stats, and Trends."
        });

        View bottomSpace = new View(a);
        body.addView(bottomSpace, new LinearLayout.LayoutParams(1, ui.dp(24)));
    }
    private void guideRow(LinearLayout parent, int tint, String title, String text) {
        LinearLayout box = ui.column();
        ui.pad(box, 0, 10);
        LinearLayout heading = ui.row();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(a);
        dot.setBackground(ui.bg(tint, 5));
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(ui.dp(9), ui.dp(9));
        dp.rightMargin = ui.dp(9);
        heading.addView(dot, dp);
        heading.addView(ui.text(title, 16, UI.TEXT, true));
        box.addView(heading);
        ui.line(box, text, 14, UI.MUTED, false, 6);
        parent.addView(box);
    }
    private void soundLegendRow(LinearLayout parent, int color, String label, String detail) {
        LinearLayout box = ui.column();
        ui.pad(box, 0, 9);
        LinearLayout heading = ui.row();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(a);
        dot.setBackground(ui.bg(color, 5));
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(ui.dp(9), ui.dp(9));
        dp.rightMargin = ui.dp(9);
        heading.addView(dot, dp);
        heading.addView(ui.text(label, 15, UI.TEXT, true));
        box.addView(heading);
        ui.line(box, detail, 13, UI.MUTED, false, 4);
        parent.addView(box);
    }
    private void bulletRow(LinearLayout parent, int tint, String title, String[] items) {
        LinearLayout box = ui.column();
        ui.pad(box, 0, 10);
        LinearLayout heading = ui.row();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(a);
        dot.setBackground(ui.bg(tint, 5));
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(ui.dp(9), ui.dp(9));
        dp.rightMargin = ui.dp(9);
        heading.addView(dot, dp);
        heading.addView(ui.text(title, 16, UI.TEXT, true));
        box.addView(heading);
        for (String item : items) {
            LinearLayout row = ui.row();
            row.setGravity(Gravity.TOP);
            View bullet = new View(a);
            bullet.setBackground(ui.bg((tint & 0x00ffffff) | 0xcc000000, 3));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ui.dp(5), ui.dp(5));
            bp.topMargin = ui.dp(7);
            bp.rightMargin = ui.dp(9);
            row.addView(bullet, bp);
            ui.weighted(row, ui.text(item, 14, UI.MUTED, false));
            ui.add(box, row, 6);
        }
        parent.addView(box);
    }
    void reminderPermission(boolean on) {
        p.edit().putBoolean("remind", on).apply();
        Reminders.schedule(a);
        a.render(true);
    }
    private LinearLayout section(LinearLayout root, String title) {
        ui.line(root, title, 15, UI.MUTED, true, 17);
        LinearLayout c = ui.column();
        c.setBackground(ui.glassBg(20));
        ui.pad(c, 16, 5);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = ui.dp(6);
        root.addView(c, lp);
        return c;
    }
    private void divider(LinearLayout parent) {
        View line = new View(a);
        line.setBackgroundColor(UI.SOFT);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, ui.dp(1));
        params.topMargin = ui.dp(2);
        params.bottomMargin = ui.dp(2);
        parent.addView(line, params);
    }
    private View goalPicker(String title, int minutes, boolean bedtime) {
        LinearLayout field = ui.row();
        field.setMinimumHeight(ui.dp(44));
        TextView label = ui.text(title, 14, UI.MUTED, false);
        field.addView(label);
        TextView time = ui.text(UI.clock(minutes), 16, UI.TEXT, false);
        ui.pad(time, 12, 8);
        time.setBackground(ui.bg(UI.SOFT, 24));
        LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(-2, -2);
        timeParams.leftMargin = ui.dp(6);
        field.addView(time, timeParams);
        field.setOnClickListener(v -> ui.timePicker(minutes, selected -> {
            SharedPreferences.Editor editor = p.edit();
            if (bedtime)
                editor.putInt("bed", selected).remove("wake");
            else
                editor.putInt("wake", selected);
            editor.apply();
            a.render(true);
        }));
        field.setFocusable(true);
        return field;
    }
    private int goalTime(boolean bedtime) {
        int bed = p.getInt("bed", 1380);
        return bedtime ? bed : p.getInt("wake", (bed + 480) % 1440);
    }
    void export(Uri uri) {
        List<Night> selection = new ArrayList<>();
        for (Night n : a.nights)
            if (!n.sample && (a.exportId == null || n.id.equals(a.exportId)))
                selection.add(n);
        boolean audio = a.includeAudio;
        a.work(() -> {
            try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null)
                    throw new IOException("Could not open the export destination.");
                a.archive.export(out, selection, audio);
            }
            a.runOnUiThread(() -> {
                if (a.visible)
                    Toast.makeText(a, "Session export saved", Toast.LENGTH_SHORT).show();
            });
        });
    }
}
