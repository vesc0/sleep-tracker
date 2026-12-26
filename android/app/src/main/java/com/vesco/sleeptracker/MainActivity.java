package com.vesco.sleeptracker;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.*;
import java.util.*;

public final class MainActivity extends Activity {
    final String[] tabs = {"Track", "History", "Trends", "Settings"};
    Archive archive;
    UI ui;
    SharedPreferences prefs;
    List<Night> nights = Collections.emptyList();
    LinearLayout body, root;
    ScrollView scroll;
    String nightId, exportId;
    boolean showHowItWorks;
    boolean includeAudio = true, visible, starting, loading = true;
    boolean alarmSaving;
    Integer alarmDraftMinutes;
    String alarmError;
    boolean selectingHistory;
    final Set<String> selectedHistory = new HashSet<>();
    int tab, page = 40;
    final int[] positions = new int[4];
    int detailY;
    TextView timer, progress;
    Detail detail;
    Trends trends;
    Preferences preferences;
    MediaPlayer player;
    View clockFace;
    TextView alarmCountdownView;
    int alarmCountdownTarget = -1;
    int clockMinute = -1;
    File playing;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable observer = this::update;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (timer != null && RecordingService.active) {
                long s = Math.max(0, (System.currentTimeMillis() - RecordingService.started) / 1000);
                timer.setText(
                    String.format(Locale.getDefault(), "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60));
            }
            if (progress != null && Analysis.running != null)
                progress.setText("Analyzing recording… " + Analysis.percent + "% · Keep Sleep Tracker open.");
            if (detail != null)
                detail.tick();
            if (clockFace != null) {
                Calendar now = Calendar.getInstance();
                int minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
                if (minute != clockMinute) {
                    clockMinute = minute;
                    clockFace.invalidate();
                    if (alarmCountdownView != null && alarmCountdownTarget >= 0)
                        alarmCountdownView.setText(alarmCountdown(alarmCountdownTarget));
                }
            }
            handler.postDelayed(this, 300);
        }
    };
    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (Build.VERSION.SDK_INT >= 30)
            getWindow().setDecorFitsSystemWindows(false);
        ui = new UI(this);
        archive = Archive.of(this);
        prefs = archive.prefs;
        detail = new Detail(this);
        trends = new Trends(this);
        preferences = new Preferences(this);
        if (saved != null) {
            tab = saved.getInt("tab");
            nightId = saved.getString("night");
            exportId = saved.getString("export");
            includeAudio = saved.getBoolean("include");
            trends.days = saved.getInt("days", 7);
            int[] positionsSaved = saved.getIntArray("positions");
            if (positionsSaved != null)
                System.arraycopy(positionsSaved, 0, positions, 0, 4);
            detailY = saved.getInt("detailY");
        }
        render(false);
    }
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        rememberScroll();
        out.putInt("tab", tab);
        out.putString("night", nightId);
        out.putString("export", exportId);
        out.putBoolean("include", includeAudio);
        out.putInt("days", trends.days);
        out.putIntArray("positions", positions);
        out.putInt("detailY", detailY);
    }
    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        Tracker.listener = observer;
        handler.post(tick);
        update();
    }
    @Override
    protected void onResume() {
        super.onResume();
        if (prefs == null)
            return;
        if (prefs.getInt("pendingWakeAlarmStage", 0) == 2) {
            int minutes = prefs.getInt("pendingWakeAlarmMinutes", 0);
            if (Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager.class).canScheduleExactAlarms()) {
                clearPendingWakeAlarm();
                scheduleWakeAlarm(minutes);
            } else {
                clearPendingWakeAlarm();
                alarmSaving = false;
                alarmError = "Allow exact alarms for Sleep Tracker to save a wake-up alarm.";
                ui.info("Wake-up alarm", alarmError);
                render(true);
            }
        }
    }
    @Override
    protected void onStop() {
        visible = false;
        syncBackCallback();
        if (Tracker.listener == observer)
            Tracker.listener = null;
        handler.removeCallbacks(tick);
        Analysis.pause();
        stopPlayer();
        super.onStop();
    }
    @Override
    protected void onDestroy() {
        stopPlayer();
        detail.reset();
        super.onDestroy();
    }
    private int generation;
    void update() {
        if (!visible)
            return;
        if (RecordingService.active || Tracker.problem != null)
            starting = false;
        if (Tracker.problem != null) {
            String problem = Tracker.problem;
            Tracker.problem = null;
            ui.info("Sleep Tracker", problem);
        }
        render(true);
        int request = ++generation;
        Tracker.storage.execute(() -> {
            try {
                List<Night> list = archive.history();
                runOnUiThread(() -> {
                    if (!visible || request != generation)
                        return;
                    nights = list;
                    loading = false;
                    int previouslySelected = selectedHistory.size();
                    selectedHistory.removeIf(id -> list.stream().noneMatch(n -> n.id.equals(id))
                        || id.equals(Analysis.running));
                    if (list.isEmpty() || (previouslySelected > 0 && selectedHistory.isEmpty()))
                        selectingHistory = false;
                    if (Tracker.endedId != null && !RecordingService.active) {
                        String ended = Tracker.endedId;
                        Tracker.endedId = null;
                        select(1);
                        open(ended);
                        Night n = selected();
                        if (n != null && n.pendingMs > 0)
                            Analysis.start(this, ended);
                    } else {
                        if (nightId != null && selected() == null)
                            nightId = null;
                        render(true);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    loading = false;
                    if (visible)
                        ui.info("Archive", e.toString());
                });
            }
        });
    }
    Night selected() {
        for (Night n : nights)
            if (n.id.equals(nightId))
                return archive.load(n.id);
        return null;
    }
    void rememberScroll() {
        if (scroll != null) {
            if (nightId == null && !showHowItWorks)
                positions[tab] = scroll.getScrollY();
            else
                detailY = scroll.getScrollY();
        }
    }
    void select(int target) {
        rememberScroll();
        stopPlayer();
        if (target != 1) {
            selectingHistory = false;
            selectedHistory.clear();
        }
        tab = target;
        nightId = null;
        showHowItWorks = false;
        detail.reset();
        render(false);
    }
    void open(String id) {
        rememberScroll();
        stopPlayer();
        nightId = id;
        showHowItWorks = false;
        detailY = 0;
        detail.reset();
        render(false);
    }
    void openHowItWorks() {
        rememberScroll();
        stopPlayer();
        nightId = null;
        showHowItWorks = true;
        detailY = 0;
        render(false);
    }
    @Override
    public void onBackPressed() {
        if (showHowItWorks) {
            showHowItWorks = false;
            render(false);
        } else if (nightId != null)
            select(tab);
        else if (selectingHistory) {
            selectingHistory = false;
            selectedHistory.clear();
            render(true);
        }
        else if (tab != 0)
            select(0);
        else
            super.onBackPressed();
    }
    private android.window.OnBackInvokedCallback backCallback;

    private void syncBackCallback() {
        if (Build.VERSION.SDK_INT < 33)
            return;
        boolean handlesBack = visible && (showHowItWorks || nightId != null || tab != 0);
        if (handlesBack && backCallback == null) {
            backCallback = this::onBackPressed;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        } else if (!handlesBack && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback = null;
        }
    }

    void render(boolean preserve) {
        syncBackCallback();
        if (preserve)
            rememberScroll();
        timer = null;
        progress = null;
        clockFace = null;
        alarmCountdownView = null;
        alarmCountdownTarget = -1;
        detail.wave = null;
        detail.fullWave = null;
        detail.fullRecording = null;
        root = ui.column();
        root.setBackground(ui.ambientBackground());
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe =
                    insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            }
            return insets;
        });
        boolean subscreen = nightId != null || showHowItWorks;
        if (subscreen || tab != 0) {
            LinearLayout header = ui.row();
            ui.pad(header, 20, 12);
            root.addView(header);
            if (showHowItWorks) {
                TextView back = ui.text("‹  Settings", 16, UI.ACCENT, true);
                ui.pad(back, 4, 10);
                back.setOnClickListener(v -> {
                    showHowItWorks = false;
                    render(false);
                });
                header.addView(back);
                TextView title = ui.text("How it works", 19, UI.TEXT, true);
                title.setGravity(Gravity.CENTER);
                ui.weighted(header, title);
                TextView spacer = ui.text("‹  Settings", 16, UI.ACCENT, true);
                ui.pad(spacer, 4, 10);
                spacer.setVisibility(View.INVISIBLE);
                header.addView(spacer);
            } else if (nightId != null) {
                TextView back = ui.text("‹  Done", 16, UI.ACCENT, true);
                ui.pad(back, 4, 10);
                back.setOnClickListener(v -> select(tab));
                header.addView(back);
                TextView title = ui.text("Session", 19, UI.TEXT, true);
                title.setGravity(Gravity.CENTER);
                ui.weighted(header, title);
                TextView delete = ui.text("Delete", 15, UI.RED, false);
                ui.pad(delete, 4, 10);
                header.addView(delete);
                delete.setOnClickListener(v -> detail.delete());
                ui.enable(delete, !busy());
            } else if (tab == 1) {
                if (selectingHistory) {
                    List<Night> eligible = new ArrayList<>();
                    for (Night n : nights)
                        if (!n.id.equals(Analysis.running))
                            eligible.add(n);
                    boolean all = !eligible.isEmpty()
                        && eligible.stream().allMatch(n -> selectedHistory.contains(n.id));
                    TextView selectAll = ui.text(all ? "Deselect all" : "Select all", 14, UI.ACCENT, true);
                    selectAll.setEnabled(!eligible.isEmpty());
                    selectAll.setAlpha(eligible.isEmpty() ? .5f : 1f);
                    selectAll.setOnClickListener(v -> {
                        if (all)
                            selectedHistory.clear();
                        else
                            eligible.forEach(n -> selectedHistory.add(n.id));
                        render(true);
                    });
                    header.addView(selectAll);
                    TextView count = ui.text(selectedHistory.size() + " selected", 18, UI.TEXT, true);
                    count.setGravity(Gravity.CENTER);
                    ui.weighted(header, count);
                    TextView cancel = ui.text("Cancel", 14, UI.ACCENT, true);
                    cancel.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                    cancel.setOnClickListener(v -> {
                        selectingHistory = false;
                        selectedHistory.clear();
                        render(true);
                    });
                    header.addView(cancel);
                } else {
                    TextView title = ui.text("History", 32, UI.TEXT, true);
                    ui.weighted(header, title);
                    if (!nights.isEmpty()) {
                        TextView select = ui.text("Select", 15, UI.ACCENT, true);
                        select.setOnClickListener(v -> {
                            selectingHistory = true;
                            selectedHistory.clear();
                            render(true);
                        });
                        header.addView(select);
                    }
                }
            } else
                header.addView(ui.text(tabs[tab], 32, UI.TEXT, true));
        }
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        scroll.addView(frame);
        body = ui.column();
        int max = ui.dp(subscreen ? 550 : 510);
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, max);
        frame.addView(body, new FrameLayout.LayoutParams(width, -1, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        ui.pad(body, 22, tab == 0 && !subscreen ? 20 : 6);
        if (showHowItWorks) {
            preferences.showHowItWorks(body);
        } else if (nightId != null) {
            Night n = selected();
            if (n != null)
                detail.show(body, n);
        } else {
            switch (tab) {
                case 0:
                    track();
                    break;
                case 1:
                    history();
                    break;
                case 2:
                    trends.show(body);
                    break;
                default:
                    preferences.show(body);
            }
            if (tab == 1 && selectingHistory)
                historySelectionFooter();
            nav();
        }
        int position = subscreen ? detailY : positions[tab];
        ScrollView sc = scroll;
        if (position > 0)
            sc.post(() -> sc.scrollTo(0, position));
    }
    private void nav() {
        LinearLayout nav = ui.row();
        ui.pad(nav, 5, 5);
        android.graphics.drawable.GradientDrawable shell = ui.glassBg(34);
        nav.setBackground(shell);
        nav.setElevation(ui.dp(8));
        int width = Math.min(ui.dp(460), getResources().getDisplayMetrics().widthPixels - ui.dp(32));
        LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(width, ui.dp(66));
        navParams.gravity = Gravity.CENTER_HORIZONTAL;
        navParams.bottomMargin = ui.dp(10);
        root.addView(nav, navParams);
        for (int i = 0; i < tabs.length; i++) {
            final int target = i;
            int color = i == tab ? UI.ACCENT : UI.MUTED;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER);
            ui.pad(item, 0, 2);
            item.setMinimumHeight(ui.dp(54));
            if (i == tab)
                item.setBackground(ui.bg(0x88090b13, 28));
            UI.Glyph icon = new UI.Glyph(this, tabs[i], color);
            item.addView(icon, new LinearLayout.LayoutParams(ui.dp(25), ui.dp(25)));
            ui.center(item, tabs[i], 12, color, i == tab, 2);
            ui.weighted(nav, item);
            item.setSelected(i == tab);
            item.setContentDescription(tabs[i]);
            item.setFocusable(true);
            item.setOnClickListener(v -> select(target));
        }
    }
    boolean busy() {
        return RecordingService.active || starting || Analysis.running != null || Tracker.managing;
    }
    private void track() {
        boolean active = RecordingService.active, paused = RecordingService.paused != null;
        boolean listening = active && !paused;
        TextView screenTitle = ui.text("Sleep Tracker", 32, UI.TEXT, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.bottomMargin = ui.dp(8);
        body.addView(screenTitle, titleParams);
        View topSpace = new View(this);
        LinearLayout.LayoutParams topSpaceParams = new LinearLayout.LayoutParams(-1, 0);
        body.addView(topSpace, topSpaceParams);
        LinearLayout center = ui.column();
        center.setGravity(Gravity.CENTER);
        long savedAlarm = prefs.getLong("wakeAlarmAt", 0);
        Integer savedAlarmMinute = savedAlarm > System.currentTimeMillis() ? alarmMinute(savedAlarm) : null;
        Integer clockAlarmMinute = alarmDraftMinutes != null ? alarmDraftMinutes : savedAlarmMinute;
        final UI.MoonMark moon;
        final TextView alarmTime;
        final TextView draftCountdown;
        if (alarmDraftMinutes != null) {
            alarmTime = ui.text(UI.clock(alarmDraftMinutes), 40, UI.TEXT, false);
            alarmTime.setGravity(Gravity.CENTER);
            center.addView(alarmTime, new LinearLayout.LayoutParams(-1, -2));
            draftCountdown = ui.text(alarmCountdown(alarmDraftMinutes), 14, UI.ACCENT, true);
            draftCountdown.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams cdLp = new LinearLayout.LayoutParams(-1, -2);
            cdLp.topMargin = ui.dp(2);
            center.addView(draftCountdown, cdLp);
            TextView subtitle = ui.text("Wake-up alarm", 14, UI.MUTED, false);
            subtitle.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
            subLp.topMargin = ui.dp(2);
            center.addView(subtitle, subLp);
            alarmCountdownView = draftCountdown;
            alarmCountdownTarget = alarmDraftMinutes;
            moon = null;
        } else {
            moon = new UI.MoonMark(this, UI.ACCENT);
            center.addView(moon, new LinearLayout.LayoutParams(ui.dp(74), ui.dp(74)));
            alarmTime = null;
            draftCountdown = null;
        }
        Runnable tap = alarmDraftMinutes != null ? () -> {}
            : active
                ? () -> ui.confirm("End this sleep session?", "Finish recording this session now.",
                    "End session", () -> service(RecordingService.STOP))
                : this::permissionToStart;
        if (active && alarmDraftMinutes == null) {
                TextView label = ui.text(paused ? "Paused" : "Listening", 17, UI.TEXT, false);
                label.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
                labelParams.topMargin = ui.dp(8);
                center.addView(label, labelParams);
            timer = ui.text(Night.durationText(System.currentTimeMillis() - RecordingService.started),
                17, UI.ACCENT, false);
            timer.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams timerParams = new LinearLayout.LayoutParams(-1, -2);
                timerParams.topMargin = ui.dp(2);
            center.addView(timer, timerParams);
                if (listening) {
                    TextView stopHint = ui.text("Tap to stop", 14, UI.MUTED, false);
                    stopHint.setGravity(Gravity.CENTER);
                    center.addView(stopHint);
                }
        } else if (alarmDraftMinutes == null && starting)
                center.addView(new ProgressBar(this), new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        else if (alarmDraftMinutes == null) {
                TextView ready = ui.text(Analysis.running != null ? "Analyzing…" : "Tap to start",
                    17, UI.MUTED, false);
                ready.setGravity(Gravity.CENTER);
                center.addView(ready);
        }
        boolean goal = prefs.getBoolean("goal", false);
        int bed = prefs.getInt("bed", 1380);
        int wake = prefs.getInt("wake", (bed + 480) % 1440);
        final boolean showSummary = alarmDraftMinutes == null;
        View dial = ui.dial(active, paused, goal, bed, wake, clockAlarmMinute, center, tap,
            alarmDraftMinutes == null ? null : m -> {
                alarmDraftMinutes = m;
                alarmError = null;
                alarmTime.setText(UI.clock(m));
                if (draftCountdown != null) {
                    draftCountdown.setText(alarmCountdown(m));
                    alarmCountdownTarget = m;
                }
            });
        clockFace = dial;
        LinearLayout.LayoutParams dialParams = new LinearLayout.LayoutParams(-1, ui.dp(344));
        body.addView(dial, dialParams);
        boolean canTap = active || (!starting && Analysis.running == null && !Tracker.managing && !loading);
        ui.enable(dial, canTap || alarmDraftMinutes != null);
        if (alarmDraftMinutes == null)
            ui.enable(center, canTap);
        else
            center.setAlpha(1f);
        center.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                int diameter = Math.round((right - left) / .57f);
                if (moon != null) {
                    int iconSize = Math.round(diameter * (listening ? .19f : .24f));
                    LinearLayout.LayoutParams iconParams = (LinearLayout.LayoutParams) moon.getLayoutParams();
                    if (iconParams.width != iconSize || iconParams.height != iconSize) {
                        iconParams.width = iconSize;
                        iconParams.height = iconSize;
                        moon.setLayoutParams(iconParams);
                    }
                }
                if (alarmTime != null)
                    alarmTime.setTextSize(Math.max(28f, Math.min(40f,
                        diameter / (float) ui.dp(344) * 40f)));
        });
        dial.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                int viewport = scroll.getHeight();
                int height = viewport - body.getPaddingTop() - body.getPaddingBottom() - screenTitle.getHeight() - ui.dp(8);
                int width = body.getWidth() - body.getPaddingLeft() - body.getPaddingRight();
                if (height <= 0 || width <= 0)
                    return;
                int diameter = Math.min(ui.dp(370), Math.min(width, Math.round(height * .54f)));
                body.setMinimumHeight(viewport);
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) dial.getLayoutParams();
                if (params.height != diameter) {
                    params.height = diameter;
                    dial.setLayoutParams(params);
                }
                int topHeight = Math.max(0, Math.round((height - diameter) * .16f));
                ViewGroup.LayoutParams spacer = topSpace.getLayoutParams();
                if (spacer.height != topHeight) {
                    spacer.height = topHeight;
                    topSpace.setLayoutParams(spacer);
                }
        });
        if (showSummary)
            scheduleSummaryRow(goal, bed, wake, savedAlarm);
        if (active) {
            if (paused) {
                ui.center(body, RecordingService.paused, 14, UI.MUTED, false, 12);
                ui.action(body, "Resume listening", () -> service(RecordingService.RETRY));
            }
        }
        alarmControls(savedAlarm);
    }
    private void scheduleSummaryRow(boolean goal, int bed, int wake, long savedAlarm) {
        boolean exists = savedAlarm > System.currentTimeMillis();
        int defaultWake = prefs.getInt("wake", (bed + 480) % 1440);
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.topMargin = ui.dp(54);
        body.addView(row, rowParams);
        summaryColumn(row, "Bed", goal ? 0xff7a6cff : 0, "Bedtime goal", goal ? UI.clock(bed) : "Off");
        summaryDivider(row);
        alarmSummaryColumn(row, exists ? UI.clock(alarmMinute(savedAlarm)) : "Set", exists, savedAlarm, defaultWake);
        summaryDivider(row);
        summaryColumn(row, "Sunrise", goal ? 0xffffb347 : 0, "Wake-up goal", goal ? UI.clock(wake) : "Off");
    }
    private static String alarmCountdown(int targetMinutes) {
        Calendar now = Calendar.getInstance();
        int current = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int diff = (targetMinutes - current + 1440) % 1440;
        if (diff == 0) diff = 1440;
        int hours = diff / 60, mins = diff % 60;
        if (hours == 0) return "in " + mins + "m";
        if (mins == 0) return "in " + hours + "h";
        return "in " + hours + "h " + mins + "m";
    }
    private void summaryDivider(LinearLayout row) {
        View line = new View(this);
        line.setBackgroundColor(0x2ec4ccff);
        row.addView(line, new LinearLayout.LayoutParams(ui.dp(1), ui.dp(92)));
    }
    private void summaryColumn(LinearLayout row, String glyph, int dotColor, String label, String value) {
        LinearLayout col = ui.column();
        col.setGravity(Gravity.CENTER);
        col.setMinimumHeight(ui.dp(118));
        ui.pad(col, 4, 14);
        ui.weighted(row, col);
        UI.Glyph icon = new UI.Glyph(this, glyph, UI.ACCENT);
        col.addView(icon, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        FrameLayout labelBox = new FrameLayout(this);
        LinearLayout.LayoutParams labelBoxParams = new LinearLayout.LayoutParams(-2, -2);
        labelBoxParams.topMargin = ui.dp(12);
        col.addView(labelBox, labelBoxParams);
        if (dotColor != 0) {
            View dot = new View(this);
            dot.setBackground(ui.bg(dotColor, 4));
            FrameLayout.LayoutParams dotParams = new FrameLayout.LayoutParams(ui.dp(7), ui.dp(7),
                Gravity.LEFT | Gravity.CENTER_VERTICAL);
            labelBox.addView(dot, dotParams);
        }
        TextView labelView = ui.text(label, 12, UI.MUTED, false);
        labelView.setGravity(Gravity.CENTER);
        ui.pad(labelView, 11, 0);
        labelBox.addView(labelView, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        TextView valueView = ui.text(value, 16, UI.TEXT, true);
        valueView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(-2, -2);
        valueParams.topMargin = ui.dp(12);
        col.addView(valueView, valueParams);
    }
    private void alarmSummaryColumn(LinearLayout row, String value, boolean exists,
                                    long savedAlarm, int defaultWake) {
        LinearLayout col = ui.column();
        col.setGravity(Gravity.CENTER);
        col.setMinimumHeight(ui.dp(146));
        ui.pad(col, 8, 16);
        android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {0x701c2238, UI.GLASS});
        cardBg.setCornerRadius(ui.dp(20));
        cardBg.setStroke(ui.dp(1), 0x4dc4ccff);
        col.setBackground(cardBg);
        LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(0, -2, 1.18f);
        colParams.leftMargin = ui.dp(6);
        colParams.rightMargin = ui.dp(6);
        row.addView(col, colParams);
        UI.Glyph icon = new UI.Glyph(this, "Alarm", UI.ACCENT);
        col.addView(icon, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
        TextView labelView = ui.text("Alarm", 12, UI.MUTED, false);
        labelView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
        labelParams.topMargin = ui.dp(9);
        col.addView(labelView, labelParams);
        LinearLayout valueRow = ui.row();
        valueRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams valueRowParams = new LinearLayout.LayoutParams(-2, -2);
        valueRowParams.topMargin = ui.dp(8);
        col.addView(valueRow, valueRowParams);
        TextView valueView = ui.text(value, exists ? 18 : 16, exists ? UI.TEXT : UI.ACCENT, true);
        valueRow.addView(valueView);
        UI.Glyph pencil = new UI.Glyph(this, "Pencil", UI.ACCENT);
        LinearLayout.LayoutParams penParams = new LinearLayout.LayoutParams(ui.dp(12), ui.dp(12));
        penParams.leftMargin = ui.dp(5);
        valueRow.addView(pencil, penParams);
        if (exists) {
            int targetMin = alarmMinute(savedAlarm);
            TextView cd = ui.text(alarmCountdown(targetMin), 11, UI.ACCENT, true);
            cd.setGravity(Gravity.CENTER);
            cd.setBackground(ui.bg(0x1fc4ccff, 12));
            ui.pad(cd, 8, 3);
            LinearLayout.LayoutParams cdLp = new LinearLayout.LayoutParams(-2, -2);
            cdLp.topMargin = ui.dp(8);
            col.addView(cd, cdLp);
            alarmCountdownView = cd;
            alarmCountdownTarget = targetMin;
        }
        col.setContentDescription(exists ? "Edit wake-up alarm, " + value : "Set wake-up alarm");
        col.setFocusable(true);
        col.setClickable(true);
        col.setOnClickListener(v -> {
            alarmDraftMinutes = exists ? alarmMinute(savedAlarm) : defaultWake;
            alarmError = null;
            render(true);
        });
    }
    private int alarmMinute(long at) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(at);
        return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
    }
    private void alarmControls(long savedAlarm) {
        if (alarmDraftMinutes == null)
            return;
        TextView exactTime = ui.center(body, "Set exact time", 16, UI.ACCENT, false, 48);
        exactTime.setMinimumHeight(ui.dp(44));
        exactTime.setOnClickListener(v -> ui.timePicker(alarmDraftMinutes, minutes -> {
            alarmDraftMinutes = minutes;
            alarmError = null;
            render(true);
        }));
        LinearLayout actions = ui.row();
        ui.add(body, actions, 8);
        Button cancel = ui.button("Cancel", false, () -> {
            alarmDraftMinutes = null;
            alarmError = null;
            render(true);
        });
        cancel.setTextSize(15);
        cancel.setBackground(ui.bg(UI.SOFT, 14));
        ui.weighted(actions, cancel);
        View spacer = new View(this);
        actions.addView(spacer, new LinearLayout.LayoutParams(ui.dp(12), 1));
        Button save = ui.button(alarmSaving ? "Saving…" : "Save", false,
            () -> saveWakeAlarm(alarmDraftMinutes));
        save.setTextSize(15);
        save.setTextColor(UI.BG);
        save.setBackground(ui.bg(UI.ACCENT, 14));
        ui.weighted(actions, save);
        ui.enable(save, !alarmSaving);
        if (savedAlarm > System.currentTimeMillis()) {
            TextView remove = ui.center(body, "Remove alarm", 16, UI.RED, false, 6);
            remove.setMinimumHeight(ui.dp(44));
            remove.setOnClickListener(v -> {
                WakeAlarm.cancel(this);
                alarmDraftMinutes = null;
                alarmError = null;
                render(true);
            });
            ui.enable(remove, !alarmSaving);
        }
        if (alarmError != null)
            ui.center(body, alarmError, 13, UI.AMBER, false, 8);
    }
    private void saveWakeAlarm(int minutes) {
        alarmSaving = true;
        alarmError = null;
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putInt("pendingWakeAlarmMinutes", minutes).putInt("pendingWakeAlarmStage", 1).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 13);
            render(true);
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && !getSystemService(AlarmManager.class).canScheduleExactAlarms()) {
            prefs.edit().putInt("pendingWakeAlarmMinutes", minutes).putInt("pendingWakeAlarmStage", 2).apply();
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                clearPendingWakeAlarm();
                alarmSaving = false;
                alarmError = "Android could not open exact alarm access settings.";
                Tracker.error(e);
            }
            return;
        }
        scheduleWakeAlarm(minutes);
    }
    private void scheduleWakeAlarm(int minutes) {
        try {
            WakeAlarm.schedule(this, minutes);
            alarmDraftMinutes = null;
            alarmSaving = false;
            alarmError = null;
            render(true);
        } catch (RuntimeException e) {
            alarmSaving = false;
            alarmError = e.getLocalizedMessage() == null ? "Could not save the wake-up alarm."
                                                         : e.getLocalizedMessage();
            Tracker.error(e);
            render(true);
        }
    }
    private void clearPendingWakeAlarm() {
        prefs.edit().remove("pendingWakeAlarmMinutes").remove("pendingWakeAlarmStage").apply();
    }
    private void permissionToStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 10);
            return;
        }
        recordingNotificationPermission();
    }
    private void recordingNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            && !prefs.getBoolean("askedRecordingNotifications", false)) {
            prefs.edit().putBoolean("askedRecordingNotifications", true).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 12);
        } else
            startListening();
    }
    private void startListening() {
        stopPlayer();
        starting = true;
        render(true);
        try {
            startForegroundService(
                new Intent(this, RecordingService.class).setAction(RecordingService.START));
        } catch (RuntimeException e) {
            starting = false;
            Tracker.error(e);
        }
    }
    private void service(String action) {
        startService(new Intent(this, RecordingService.class).setAction(action));
    }
    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (code == 10) {
            if (ok)
                recordingNotificationPermission();
            else
                ui.confirm("Microphone access", "Allow microphone access to record nighttime sounds.",
                    "Open settings",
                    ()
                        -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName()))));
        } else if (code == 12)
            startListening();
        else if (code == 11) {
            preferences.reminderPermission(ok);
            if (!ok)
                ui.info("Bedtime reminder",
                    "Allow notifications in Android settings to receive bedtime reminders.");
        } else if (code == 13) {
            int minutes = prefs.getInt("pendingWakeAlarmMinutes", 0);
            clearPendingWakeAlarm();
            if (ok) {
                saveWakeAlarm(minutes);
            } else {
                alarmSaving = false;
                alarmError = "Allow notifications so the wake-up alarm can alert you.";
                ui.info("Notifications required", alarmError);
                render(true);
            }
        }
    }
    private void history() {
        if (BuildConfig.DEBUG) {
            boolean sample = nights.stream().anyMatch(n -> n.sample);
            ui.enable(ui.action(body, sample ? "Clear sample data" : "Add 60 days of sample data",
                          () -> work(() -> Samples.toggle(archive))),
                !busy() && !loading);
        }
        if (nights.isEmpty()) {
            ui.empty(body, loading ? "Loading sessions…" : "No sessions yet",
                loading ? null : "Your sessions and saved clips will appear here.");
        }
        for (int i = 0; i < Math.min(page, nights.size()); i++) {
            Night n = nights.get(i);
            nightRow(body, n, Night.format(n.start, "EEEE, MMM d"));
        }
        if (page < nights.size())
            ui.action(body, "Show more sessions", () -> {
                page += 40;
                render(true);
            });
    }
    private void historySelectionFooter() {
        LinearLayout footer = ui.row();
        ui.pad(footer, 22, 8);
        TextView count = ui.text(selectedHistory.size() + " selected", 15, UI.MUTED, false);
        ui.weighted(footer, count);
        Button delete = ui.button("Delete", false, () -> {
            int amount = selectedHistory.size();
            if (amount == 0)
                return;
            String title = amount == 1 ? "Delete 1 session" : "Delete " + amount + " sessions";
            ui.confirm("Delete selected sessions?",
                "This permanently deletes " + amount
                    + (amount == 1 ? " session and its recordings." : " sessions and their recordings."),
                title, true, this::deleteSelectedHistory);
        });
        delete.setTextColor(UI.RED);
        delete.setBackground(ui.bg(UI.SOFT, 12));
        ui.enable(delete, !selectedHistory.isEmpty() && !Tracker.managing && Analysis.running == null);
        footer.addView(delete);
        root.addView(footer, new LinearLayout.LayoutParams(-1, -2));
    }
    private void toggleHistorySelection(Night night) {
        if (night.id.equals(Analysis.running))
            return;
        selectingHistory = true;
        if (!selectedHistory.add(night.id))
            selectedHistory.remove(night.id);
        render(true);
    }
    private void deleteSelectedHistory() {
        if (selectedHistory.isEmpty() || Tracker.managing || Analysis.running != null)
            return;
        Set<String> ids = new HashSet<>(selectedHistory);
        stopPlayer();
        work(() -> {
            for (String id : ids)
                archive.delete(id);
            Tracker.retention(archive);
        });
    }
    void nightRow(LinearLayout parent, Night n, String title) {
        LinearLayout c = ui.card(parent), row = ui.row();
        c.addView(row);
        UI.Glyph icon = new UI.Glyph(this, "Track", UI.ACCENT);
        icon.setBackground(ui.bg(UI.SOFT, 12));
        ui.pad(icon, 9, 9);
        row.addView(icon, new LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)));
        LinearLayout words = ui.column();
        ui.pad(words, 10, 0);
        ui.weighted(row, words);
        ui.line(words, title, 17, UI.TEXT, true, 0);
        if (n.sample || n.interrupted)
            ui.line(words, n.sample ? "Sample session" : "Interrupted", 12, UI.MUTED, false, 4);
        LinearLayout metrics = ui.row();
        ui.add(words, metrics, 5);
        metrics.addView(ui.text(Night.durationText(n.duration), 14, UI.durationColor(n.duration), true));
        metrics.addView(ui.text("  ·  ", 13, UI.MUTED, false));
        metrics.addView(ui.text(n.pendingMs > 0 ? "Analysis pending" : n.episodeCount(-1) + " episodes", 14,
            n.pendingMs > 0 ? UI.MUTED : UI.countColor(n.episodeCount(-1)), true));
        if (selectingHistory) {
            boolean selected = selectedHistory.contains(n.id);
            TextView mark = ui.text(selected ? "●" : "○", 22, selected ? UI.ACCENT : UI.MUTED, true);
            mark.setContentDescription(selected ? "Selected" : "Not selected");
            row.addView(mark);
        } else
            row.addView(ui.text("›", 23, UI.MUTED, false));
        c.setOnClickListener(v -> {
            if (selectingHistory)
                toggleHistorySelection(n);
            else
                open(n.id);
        });
        c.setOnLongClickListener(v -> {
            toggleHistorySelection(n);
            return true;
        });
        c.setFocusable(true);
    }
    interface Job {
        void run() throws Exception;
    }
    void work(Job job) {
        if (Tracker.managing || Analysis.running != null)
            return;
        Tracker.managing = true;
        render(true);
        Tracker.storage.execute(() -> {
            try {
                job.run();
            } catch (Exception e) {
                Tracker.error(e);
            } finally {
                Tracker.managing = false;
                Tracker.changed();
            }
        });
    }
    void play(File file, double fraction, boolean toggle) {
        if (RecordingService.active || !file.isFile())
            return;
        if (file.equals(playing) && player != null) {
            if (toggle) {
                if (player.isPlaying())
                    player.pause();
                else
                    player.start();
                render(true);
            } else {
                player.seekTo((int) (player.getDuration() * fraction));
            }
            return;
        }
        stopPlayer();
        try {
            player = new MediaPlayer();
            player.setDataSource(file.getPath());
            player.prepare();
            player.seekTo((int) (player.getDuration() * fraction));
            playing = file;
            player.setOnCompletionListener(p -> {
                stopPlayer();
                render(true);
            });
            player.setOnErrorListener((p, w, e) -> {
                stopPlayer();
                render(true);
                return true;
            });
            player.start();
            render(true);
        } catch (Exception e) {
            stopPlayer();
            Tracker.error(e);
        }
    }
    void playEpisode(Night night, Night.Episode episode) {
        prepareEpisodeAudio(night, episode, true);
    }
    void prepareEpisodeAudio(Night night, Night.Episode episode) {
        prepareEpisodeAudio(night, episode, false);
    }
    private void prepareEpisodeAudio(Night night, Night.Episode episode, boolean playWhenReady) {
        String key = episode.review == null ? episode.sound.ordinal() + ":" + episode.start
                                            : episode.review.id();
        File cached = detail.episodeAudio.get(key);
        if (cached != null && cached.isFile()) {
            if (playWhenReady) {
                Double start = detail.episodeStartFractions.get(key);
                play(cached, start == null ? 0.0 : start, true);
            }
            return;
        }
        Tracker.managing = true;
        render(true);
        Tracker.storage.execute(() -> {
            File result = null;
            Exception failure = null;
            try {
                result = createEpisodeAudio(night, episode);
            } catch (Exception e) {
                failure = e;
            }
            File ready = result;
            Exception problem = failure;
            runOnUiThread(() -> {
                Tracker.managing = false;
                if (problem != null)
                    Tracker.error(problem);
                else if (ready != null && visible && night.id.equals(nightId)) {
                    detail.episodeAudio.put(key, ready);
                    if (playWhenReady) {
                        Double start = detail.episodeStartFractions.get(key);
                        play(ready, start == null ? 0.0 : start, true);
                    }
                } else if (ready != null)
                    ready.delete();
                Tracker.changed();
            });
        });
    }
    private File createEpisodeAudio(Night night, Night.Episode episode) throws IOException {
        File output = File.createTempFile("sleep-episode-", ".wav", getCacheDir());
        int written = 0;
        try (WaveFile wave = new WaveFile(output, night.rate)) {
            for (Night.Segment segment : episode.clips) {
                File source = archive.audio(night.id, segment.id);
                if (!source.isFile())
                    continue;
                short[] samples = AudioCodec.samples(source);
                long fromMs = Math.max(0, episode.start - segment.start);
                long toMs = Math.min(segment.length, episode.end - segment.start);
                int from = (int) Math.max(0, Math.min(samples.length,
                    (long) Math.floor(fromMs * night.rate / 1000.0)));
                int to = (int) Math.max(from, Math.min(samples.length,
                    (long) Math.ceil(toMs * night.rate / 1000.0)));
                if (to == from)
                    continue;
                ByteBuffer pcm = ByteBuffer.allocate((to - from) * 2).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = from; i < to; i++)
                    pcm.putShort(samples[i]);
                wave.append(pcm.array());
                written += to - from;
            }
            if (written == 0)
                throw new IOException("No playable audio is available for this episode.");
        } catch (IOException | RuntimeException e) {
            output.delete();
            throw e;
        }
        return output;
    }
    void stopPlayer() {
        if (player != null) {
            player.release();
            player = null;
        }
        playing = null;
    }
    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == 50 && result == RESULT_OK && data != null && data.getData() != null)
            preferences.export(data.getData());
    }
}
