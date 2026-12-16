package com.vesco.sleeptracker;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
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
        c = section(body, "Sounds to detect");
        Night.Sound[] sounds = Night.Sound.values();
        for (int i = 0; i < sounds.length; i++) {
            Night.Sound s = sounds[i];
            int mask = p.getInt("sounds", 7);
            ui.toggle(c, s.title, (mask & s.bit) != 0, on -> {
                int current = p.getInt("sounds", 7);
                p.edit().putInt("sounds", on ? current | s.bit : current & ~s.bit).apply();
            });
            if (i < sounds.length - 1)
                divider(c);
        }
        c = section(body, "Recording");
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
        ui.line(c, (selectedQuality.compressed() ? "AAC" : "Uncompressed PCM") + " · about "
                + selectedQuality.megabytesPerHour() + " MB per hour.",
            13, UI.MUTED, false, 4);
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
        ui.rowAction(c, "How Sleep tracker works", "",
            () -> ui.info("How Sleep tracker works",
                "RECORDING\n"
                    + "Sleep duration adds up the time Android recorded. For example, an eight-hour "
                    + "session with a ten-minute microphone gap shows about 7 h 50 min. Time spent awake "
                    + "while recording continues still counts; this is not a sleep-stage measurement.\n\n"
                    + "INTERRUPTIONS\n"
                    + "A call, another app, or Android can interrupt microphone access. With Resume after "
                    + "interruptions on, Sleep tracker tries to continue when the microphone is available. "
                    + "Review interruption times and gaps in History.\n\n"
                    + "SOUND DETECTION\n"
                    + "Audio is processed on your phone in segments of about eight seconds. After a "
                    + "session, the on-device YAMNet model scores shorter windows within each segment. "
                    + "Analysis runs while the app is open; if it stops, continue from the session in "
                    + "History. Android and iOS use different audio pipelines and classifiers, so they may "
                    + "not label the same sound identically.\n\n"
                    + "SAVED SOUNDS AND EPISODES\n"
                    + "A window is kept when an enabled sound is the model's highest-scoring label and "
                    + "its confidence reaches 55%. One clip can contain more than one sound. Sleep talking "
                    + "means speech was detected; it could come from someone else, a television, or another "
                    + "source. Detections of the same sound are grouped across pauses of up to 12 seconds "
                    + "for snoring, 4 seconds for speech, or 3 seconds for coughing. In History, play an "
                    + "episode, show it on the recording timeline, edit its labels, or dismiss it.\n\n"
                    + "RECORDING LEVELS\n"
                    + "Levels use dBFS. Values closer to zero are louder. Quiet is the 10th percentile; "
                    + "Typical is the median. Average uses signal power across recorded segments, and Peak "
                    + "is the loudest sample. Phone placement and microphone sensitivity affect the values, "
                    + "so compare nights with your phone in the same spot.\n\n"
                    + "TRENDS AND CHECK-INS\n"
                    + "Episodes per hour divides the episode count by recorded hours. Compare tags groups "
                    + "nights with a check-in by the tags you selected. Rested rating averages only nights "
                    + "you rated.\n\n"
                    + "SAVED AUDIO\n"
                    + "After analysis, Sleep tracker keeps audio for detected sounds. Compact, Standard, "
                    + "and High use AAC at 32, 64, and 128 kbps; Raw options keep PCM. Keep full recording "
                    + "must be enabled before a session. Retention and Clear recordings remove audio, while "
                    + "session details and Trends remain."));
        divider(c);
        ui.rowAction(c, "About", "",
            () -> {
                AlertDialog dialog = new AlertDialog.Builder(a)
                    .setTitle("Sleep tracker")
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
    void reminderPermission(boolean on) {
        p.edit().putBoolean("remind", on).apply();
        Reminders.schedule(a);
        a.render(true);
    }
    private LinearLayout section(LinearLayout root, String title) {
        ui.line(root, title, 15, UI.MUTED, true, 17);
        LinearLayout c = ui.column();
        c.setBackground(ui.bg(UI.CARD, 20));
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
