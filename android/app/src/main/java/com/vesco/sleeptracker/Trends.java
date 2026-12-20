package com.vesco.sleeptracker;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.*;

final class Trends {
    final MainActivity a;
    final UI ui;
    int days = 7, filter = -1, tag = 0, selected = -1;
    String selectedChart = "";
    Trends(MainActivity a) {
        this.a = a;
        this.ui = a.ui;
    }
    static final class Day {
        LocalDate date;
        final List<Night> nights = new ArrayList<>();
        long duration, analyzedMs;
        int ratings, tags;
        double ratingSum;
        boolean checked;
        double rating() {
            return ratings == 0 ? Double.NaN : ratingSum / ratings;
        }
        double count(int selected) {
            boolean available = false;
            int count = 0;
            for (Night n : nights) {
                if (n.pendingMs != 0 || n.enabled == 0)
                    continue;
                boolean eligible = selected < 0 || (n.enabled & (1 << selected)) != 0;
                int episodes = n.episodeCount(selected);
                count += episodes;
                available |= eligible || episodes > 0;
            }
            return available ? count : Double.NaN;
        }
        void add(Night n) {
            nights.add(n);
            duration += n.duration;
            tags |= n.tags;
            checked |= Detail.hasCheck(n);
            if (n.rating > 0) {
                ratingSum += n.rating;
                ratings++;
            }
            if (n.pendingMs == 0 && n.enabled != 0)
                analyzedMs += n.duration;
        }
    }
    List<Day> group() {
        LocalDate end = Night.nightDate(System.currentTimeMillis());
        Map<LocalDate, Day> map = new LinkedHashMap<>();
        for (int i = days - 1; i >= 0; i--) {
            Day day = new Day();
            day.date = end.minusDays(i);
            map.put(day.date, day);
        }
        for (Night n : a.nights) {
            Day d = map.get(Night.nightDate(n.start));
            if (d != null && n.duration > 0)
                d.add(n);
        }
        return new ArrayList<>(map.values());
    }
    static boolean hasTrackedNights(List<Night> nights, int period, long nowMs) {
        LocalDate end = Night.nightDate(nowMs);
        LocalDate start = end.minusDays(period - 1);
        for (Night n : nights) {
            if (n.duration <= 0)
                continue;
            LocalDate date = Night.nightDate(n.start);
            if (!date.isBefore(start) && !date.isAfter(end))
                return true;
        }
        return false;
    }
    void show(LinearLayout body) {
        List<Day> all = group();
        long total = 0;
        int tracked = 0, rated = 0;
        double ratings = 0;
        for (Day d : all) {
            if (d.duration > 0) {
                total += d.duration;
                tracked++;
            }
            if (d.ratings > 0) {
                ratings += d.rating();
                rated++;
            }
        }
        if (tracked > 0 || hasTrackedNights(a.nights, 30, System.currentTimeMillis())) {
            LinearLayout range = ui.row();
            ui.add(body, range, 4);
            for (int period : new int[] {7, 30}) {
                Button b = ui.button(period + " Days", false, () -> {
                    days = period;
                    selected = -1;
                    a.render(true);
                });
                b.setSelected(days == period);
                b.setTextColor(days == period ? UI.BG : UI.MUTED);
                b.setBackground(ui.bg(days == period ? UI.ACCENT : UI.CARD, 12));
                ui.weighted(range, b);
            }
        }
        if (tracked == 0) {
            ui.empty(body, "No tracked nights yet", "Record a session to see your sleep trends.");
            return;
        }
        LinearLayout c = section(body, "Sleep duration",
            "Total recorded time per night (excluding mic gaps). Dashed line = average.\n\n"
                + "Green: 7h+ · Yellow: 6–7h · Red: under 6h");
        long avg = total / tracked;
        averageRow(c, "Avg. · " + tracked + "/" + days + " nights", Night.durationText(avg),
            UI.durationColor(avg), 26, 10);
        chart(c, all, "duration", avg / 3600000.0);
        links(c, all, "duration");
        String[] sounds = {"All sounds", "Snoring", "Sleep talking", "Coughing"};
        c = section(body, "Nighttime sounds",
            "Detected episodes per analyzed night (dismissed episodes excluded). Dashed line = average.\n\n"
                + "Green: 0 · Yellow: 1–5 · Red: 6+",
            () -> ui.chooser("Sound type", sounds, filter + 1, i -> {
            filter = i - 1;
            a.render(true);
        }));
        double soundTotal = 0;
        int analyzedNights = 0;
        for (Day day : all) {
            double count = day.count(filter);
            if (Double.isFinite(count)) {
                soundTotal += count;
                analyzedNights++;
            }
        }
        if (analyzedNights > 0) {
            double averageSounds = soundTotal / analyzedNights;
            averageRow(c, "Avg. episodes/night · " + analyzedNights + "/" + days + " nights",
                String.format(Locale.getDefault(), "%.1f", averageSounds), UI.countColor((int) Math.round(averageSounds)),
                24, 10);
            chart(c, all, "sounds", averageSounds);
            links(c, all, "sounds");
        } else
            ui.line(c, "No analyzed nights for this sound selection.", 14, UI.MUTED, false, 10);
        c = section(body, "Rested rating",
            "Your morning check-in ratings (1–5). Dashed line = average of rated nights.");
        if (rated > 0) {
            double value = ratings / rated;
            averageRow(c, "Avg. · " + rated + (rated == 1 ? " rated night" : " rated nights"),
                String.format(Locale.getDefault(), "%.1f", value), 0xff818cf8, 26, 8);
            chart(c, all, "rating", value);
            links(c, all, "rating");
        } else
            ui.line(c, "Add a sleep rating to chart how rested you feel.", 14, UI.MUTED, false, 10);
        c = section(body, "Bedtime consistency",
            "Each capsule spans your bedtime (purple) to wake-up (amber). Dashed lines = typical bedtime and "
                + "wake-up; shaded band = your goal window (when enabled in Settings).");
        Double averageBedtime = averageTiming(all, true);
        Double averageWake = averageTiming(all, false);
        if (averageBedtime != null || averageWake != null) {
            LinearLayout averages = ui.row();
            averages.setGravity(Gravity.CENTER_VERTICAL);
            ui.add(c, averages, 8);
            averages.addView(timingStat("Typical bedtime", 0xff7a6cff, 0xffa5b4fc, averageBedtime));
            View sep = new View(a);
            sep.setBackgroundColor(0x1fffffff);
            LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(ui.dp(1), ui.dp(30));
            sepLp.leftMargin = ui.dp(18);
            sepLp.rightMargin = ui.dp(18);
            averages.addView(sep, sepLp);
            averages.addView(timingStat("Typical wake-up", 0xffffb347, 0xfffcd34d, averageWake));
        }
        chart(c, all, "timing", Double.NaN);
        links(c, all, "timing");
        c = section(body, "Compare tags",
            "Compares average duration, sound episodes, and sleep rating on checked-in nights with vs. "
                + "without the selected tag. Percentages show the difference.");
        String[] tagNames = new String[Night.TAG_ORDER.length];
        int selectedTag = 0;
        for (int i = 0; i < Night.TAG_ORDER.length; i++) {
            tagNames[i] = Night.TAGS[Night.TAG_ORDER[i]];
            if (Night.TAG_ORDER[i] == tag)
                selectedTag = i;
        }
        final int initialTag = selectedTag;
        ui.action(c, Night.TAGS[tag] + "  ▾", () -> ui.chooser("Compare tag", tagNames, initialTag, i -> {
            tag = Night.TAG_ORDER[i];
            a.render(true);
        }));
        compare(c, all);
    }
    private LinearLayout timingStat(String label, int dotColor, int valueColor, Double hour) {
        LinearLayout col = ui.column();
        LinearLayout topRow = ui.row();
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(a);
        dot.setBackground(ui.bg(dotColor, 4));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(7), ui.dp(7));
        dotLp.rightMargin = ui.dp(5);
        topRow.addView(dot, dotLp);
        topRow.addView(ui.text(label, 12, UI.MUTED, false));
        col.addView(topRow);
        ui.line(col, hour == null ? "—" : timeText(hour), 20, hour == null ? UI.MUTED : valueColor, true, 2);
        return col;
    }
    private int goal(boolean bed) {
        int b = a.prefs.getInt("bed", 1380);
        return bed ? b : a.prefs.getInt("wake", (b + 480) % 1440);
    }
    private Double averageTiming(List<Day> days, boolean bedtime) {
        double total = 0;
        int count = 0;
        for (Day day : days) {
            long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
            for (Night night : day.nights) {
                first = Math.min(first, night.start);
                last = Math.max(last, night.end);
            }
            if (first != Long.MAX_VALUE) {
                total += timing(bedtime ? first : last, day.date);
                count++;
            }
        }
        return count == 0 ? null : total / count;
    }
    private static String timeText(double hour) {
        return UI.clock((int) Math.round(hour * 60) % 1440);
    }
    private LinearLayout section(LinearLayout body, String title, String help) {
        return section(body, title, help, null);
    }
    private LinearLayout section(LinearLayout body, String title, String help, Runnable headerAction) {
        LinearLayout c = ui.card(body), header = ui.row();
        c.addView(header);
        ui.weighted(header, ui.text(title, 19, UI.TEXT, true));
        if (headerAction != null) {
            FrameLayout filterButton = new FrameLayout(a);
            filterButton.addView(new UI.Glyph(a, filter < 0 ? "Filter" : "FilterFilled",
                filter < 0 ? UI.MUTED : UI.ACCENT),
                new FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER));
            filterButton.setContentDescription("Filter nighttime sounds");
            filterButton.setFocusable(true);
            filterButton.setClickable(true);
            filterButton.setOnClickListener(v -> headerAction.run());
            header.addView(filterButton, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        }
        TextView info = ui.text("ⓘ", 20, UI.ACCENT, false);
        ui.pad(info, 8, 5);
        header.addView(info);
        info.setContentDescription("About " + title);
        info.setOnClickListener(v -> ui.info(title, help));
        return c;
    }
    private void averageRow(LinearLayout parent, String description, String value, int color, float size,
                           int gap) {
        LinearLayout row = ui.row();
        ui.add(parent, row, gap);
        row.addView(ui.text(value, size, color, true));
        TextView label = ui.text(description, 13, UI.MUTED, false);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
        labelParams.leftMargin = ui.dp(8);
        row.addView(label, labelParams);
    }
    private void compare(LinearLayout c, List<Day> all) {
        List<Day> with = new ArrayList<>(), without = new ArrayList<>();
        for (Day day : all)
            if (day.checked)
                ((day.tags & (1 << tag)) != 0 ? with : without).add(day);
        LinearLayout headings = ui.row();
        headings.addView(ui.text("Avg.", 13, UI.MUTED, false), new LinearLayout.LayoutParams(0, -2, 1.2f));
        ui.weighted(headings, comparisonHeading("With tag", with.size()));
        ui.weighted(headings, comparisonHeading("Without tag", without.size()));
        ui.add(c, headings, 9);
        divider(c);

        List<Double> durationWith = new ArrayList<>(), durationWithout = new ArrayList<>();
        List<Double> episodesWith = new ArrayList<>(), episodesWithout = new ArrayList<>();
        List<Double> ratingWith = new ArrayList<>(), ratingWithout = new ArrayList<>();
        for (Day day : with) {
            if (day.duration > 0) durationWith.add((double) day.duration);
            double episodes = day.count(-1);
            if (Double.isFinite(episodes)) episodesWith.add(episodes);
            if (day.ratings > 0) ratingWith.add(day.rating());
        }
        for (Day day : without) {
            if (day.duration > 0) durationWithout.add((double) day.duration);
            double episodes = day.count(-1);
            if (Double.isFinite(episodes)) episodesWithout.add(episodes);
            if (day.ratings > 0) ratingWithout.add(day.rating());
        }
        comparisonRow(c, "Sleep duration", durationWith, durationWithout, "nights", "duration");
        divider(c);
        comparisonRow(c, "Episodes", episodesWith, episodesWithout, "analyzed", "episodes");
        divider(c);
        comparisonRow(c, "Sleep rating", ratingWith, ratingWithout, "rated", "rating");
    }
    private View comparisonHeading(String title, int count) {
        LinearLayout heading = ui.column();
        heading.setGravity(Gravity.CENTER);
        TextView titleView = ui.text(title, 14, UI.TEXT, true);
        titleView.setGravity(Gravity.CENTER);
        heading.addView(titleView, new LinearLayout.LayoutParams(-1, -2));
        TextView countView = ui.text(count + (count == 1 ? " night" : " nights"), 12, UI.MUTED, false);
        countView.setGravity(Gravity.CENTER);
        heading.addView(countView, new LinearLayout.LayoutParams(-1, -2));
        return heading;
    }
    private void comparisonRow(LinearLayout parent, String title, List<Double> with, List<Double> without,
                               String countLabel, String kind) {
        LinearLayout row = ui.row();
        TextView name = ui.text(title, 14, UI.TEXT, false);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1.2f));
        ui.weighted(row, comparisonValue(with, countLabel, kind, true, without));
        ui.weighted(row, comparisonValue(without, countLabel, kind, false, with));
        ui.add(parent, row, 12);
    }
    private View comparisonValue(List<Double> values, String countLabel, String kind, boolean tagged,
                                 List<Double> other) {
        LinearLayout cell = ui.column();
        cell.setGravity(Gravity.CENTER);
        Double mean = values.isEmpty() ? null : values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        if (mean == null) {
            TextView missing = ui.text("—", 15, UI.MUTED, false);
            missing.setGravity(Gravity.CENTER);
            cell.addView(missing);
            return cell;
        }
        String text;
        int color;
        switch (kind) {
            case "duration":
                text = Night.durationText(mean.longValue());
                color = UI.durationColor(mean.longValue());
                break;
            case "episodes":
                text = String.format(Locale.getDefault(), "%.1f", mean);
                color = mean == 0 ? UI.GREEN : mean <= 5 ? UI.AMBER : UI.RED;
                break;
            default:
                text = String.format(Locale.getDefault(), "%.1f", mean);
                color = UI.ratingColor(mean);
        }
        TextView value = ui.text(text, 16, color, true);
        value.setGravity(Gravity.CENTER);
        cell.addView(value);
        String unit = "nights".equals(countLabel) && values.size() == 1 ? "night" : countLabel;
        TextView count = ui.text(values.size() + " " + unit, 12, UI.MUTED, false);
        count.setGravity(Gravity.CENTER);
        cell.addView(count);
        if (tagged && !other.isEmpty()) {
            double baseline = other.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            if (baseline > 0) {
                double pct = 100 * (mean - baseline) / baseline;
                String percent = String.format(Locale.getDefault(), Math.abs(pct - Math.rint(pct)) < .05
                    ? "%.0f%%" : "%.1f%%", Math.abs(pct));
                if (pct > 0)
                    percent = "+" + percent;
                else if (pct < 0)
                    percent = "−" + percent;
                TextView change = ui.text(percent, 12, UI.MUTED, true);
                change.setGravity(Gravity.CENTER);
                cell.addView(change);
            }
        }
        return cell;
    }
    private void divider(LinearLayout parent) {
        View line = new View(a);
        line.setBackgroundColor(UI.SOFT);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, ui.dp(1));
        params.topMargin = ui.dp(4);
        params.bottomMargin = ui.dp(4);
        parent.addView(line, params);
    }
    private void links(LinearLayout c, List<Day> all, String kind) {
        if (!selectedChart.equals(kind) || selected < 0 || selected >= all.size())
            return;
        Day d = all.get(selected);
        LinearLayout heading = ui.row();
        ui.add(c, heading, 10);
        ui.weighted(heading,
            ui.text(d.date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy")), 15, UI.TEXT, true));
        TextView close = ui.text("×", 22, UI.MUTED, true);
        ui.pad(close, 8, 2);
        close.setContentDescription("Close selected night details");
        close.setOnClickListener(v -> {
            selected = -1;
            selectedChart = "";
            a.render(true);
        });
        heading.addView(close);
        if (d.nights.isEmpty())
            ui.line(c, "No sessions recorded", 14, UI.MUTED, false, 6);
        for (Night n : d.nights) {
            LinearLayout row = ui.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            ui.pad(row, 4, 8);
            ui.add(c, row, 4);
            FrameLayout badge = new FrameLayout(a);
            badge.setBackground(ui.bg(0x1ac4ccff, 12));
            badge.addView(new UI.Glyph(a, "Track", UI.ACCENT),
                new FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(ui.dp(42), ui.dp(42));
            badgeLp.rightMargin = ui.dp(12);
            row.addView(badge, badgeLp);
            LinearLayout info = ui.column();
            ui.weighted(row, info);
            ui.line(info, Night.format(n.start, "HH:mm"), 16, UI.TEXT, true, 0);
            if (n.sample)
                ui.line(info, "Sample session", 12, UI.MUTED, false, 2);
            LinearLayout stats = ui.row();
            ui.add(info, stats, 3);
            stats.addView(ui.text(Night.durationText(n.duration), 14, UI.durationColor(n.duration), true));
            stats.addView(ui.text("  ·  ", 14, UI.MUTED, false));
            String episodes = n.pendingMs > 0 ? "Pending"
                : n.episodes.size() + (n.episodes.size() == 1 ? " episode" : " episodes");
            int epColor = n.pendingMs > 0 ? UI.MUTED : UI.countColor(n.episodes.size());
            stats.addView(ui.text(episodes, 14, epColor, true));
            row.addView(ui.text("›", 20, UI.MUTED, false));
            row.setFocusable(true);
            row.setClickable(true);
            row.setOnClickListener(v -> a.open(n.id));
        }
    }
    private void chart(LinearLayout c, List<Day> all, String kind, double average) {
        c.addView(new Plot(all, kind, average), new LinearLayout.LayoutParams(-1, ui.dp(167)));
        if (!all.isEmpty()) {
            DateTimeFormatter range = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault());
            ui.center(c, all.get(0).date.format(range) + " – " + all.get(all.size() - 1).date.format(range),
                12, UI.MUTED, false, 7);
        }
    }
    private static double timing(long ms, LocalDate evening) {
        ZonedDateTime t = Night.local(ms);
        return 24 * (t.toLocalDate().toEpochDay() - evening.toEpochDay()) + t.getHour()
            + t.getMinute() / 60.0;
    }
    private final class Plot extends View {
        final List<Day> data;
        final String kind;
        final double average;
        final Paint p = new Paint(1);
        double min = 0, max = 1, bedGoal, wakeGoal, bedAverage = Double.NaN, wakeAverage = Double.NaN;
        float left, right, top, bottom, slot;
        Plot(List<Day> data, String kind, double average) {
            super(a);
            this.data = data;
            this.kind = kind;
            this.average = average;
            setFocusable(true);
            StringBuilder description = new StringBuilder(kind + " chart. ");
            for (Day d : data) {
                if (kind.equals("timing"))
                    for (Night n : d.nights) {
                        double start = timing(n.start, d.date), end = timing(n.end, d.date);
                        if (max == 1) {
                            min = start;
                            max = end;
                        }
                        min = Math.min(min, start);
                        max = Math.max(max, end);
                        description.append(d.date)
                            .append(' ')
                            .append(Night.format(n.start, "HH:mm"))
                            .append(" to ")
                            .append(Night.format(n.end, "HH:mm"))
                            .append(". ");
                    }
                else {
                    double v = value(d);
                    if (Double.isFinite(v)) {
                        max = Math.max(max, v);
                        description.append(d.date)
                            .append(' ')
                            .append(String.format(Locale.getDefault(), "%.1f", v))
                            .append(". ");
                    }
                }
            }
            if (kind.equals("timing")) {
                bedGoal = goal(true) / 60.0;
                if (bedGoal < 12)
                    bedGoal += 24;
                wakeGoal = bedGoal + ((goal(false) - goal(true) + 1440) % 1440) / 60.0;
                Double averageBed = averageTiming(data, true), averageWake = averageTiming(data, false);
                bedAverage = averageBed == null ? Double.NaN : averageBed;
                wakeAverage = averageWake == null ? Double.NaN : averageWake;
                if (a.prefs.getBoolean("goal", false)) {
                    min = Math.min(min, bedGoal);
                    max = Math.max(max, wakeGoal);
                }
                if (Double.isFinite(bedAverage)) {
                    min = Math.min(min, bedAverage);
                    max = Math.max(max, bedAverage);
                }
                if (Double.isFinite(wakeAverage)) {
                    min = Math.min(min, wakeAverage);
                    max = Math.max(max, wakeAverage);
                }
                min = Math.floor(min) - 1;
                max = Math.ceil(max) + 1;
            } else if (kind.equals("rating")) {
                min = 0.5;
                max = 5.5;
            } else {
                max = Math.max(1.0, max) * 1.1;
            }
            setContentDescription(description.toString());
        }
        double value(Day d) {
            switch (kind) {
                case "duration":
                    return d.duration > 0 ? d.duration / 3600000.0 : Double.NaN;
                case "sounds":
                    return d.count(filter);
                default:
                    return d.rating();
            }
        }
        private List<Double> yTicks() {
            List<Double> out = new ArrayList<>();
            if (kind.equals("rating")) {
                out.add(1.0);
                out.add(3.0);
                out.add(5.0);
                return out;
            }
            double span = Math.max(1, max - min);
            int step = kind.equals("timing") ? timingStep(span) : niceStep(span, 4);
            double start = kind.equals("timing") ? Math.ceil(min / step) * step : 0;
            for (double v = start; v <= max + 1e-6; v += step)
                out.add(v);
            return out;
        }
        private int timingStep(double span) {
            for (int s : new int[] {2, 3, 4, 6})
                if (span / s <= 5)
                    return s;
            return 6;
        }
        private int niceStep(double span, int targetTicks) {
            double raw = span / Math.max(1, targetTicks);
            double mag = Math.pow(10, Math.floor(Math.log10(Math.max(1e-6, raw))));
            double norm = raw / mag;
            int base = norm <= 1.2 ? 1 : norm <= 2.5 ? 2 : norm <= 5 ? 5 : 10;
            return Math.max(1, (int) Math.round(base * mag));
        }
        float y(double v) {
            if (kind.equals("timing"))
                return (float) (top + (v - min) / (max - min) * (bottom - top));
            return (float) (bottom - (v - min) / (max - min) * (bottom - top));
        }
        void reference(Canvas c, double value, int color, boolean dashed) {
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(ui.dp(1.2f));
            p.setColor(color);
            p.setPathEffect(dashed ? new DashPathEffect(new float[] {ui.dp(5), ui.dp(4)}, 0) : null);
            c.drawLine(left, y(value), right, y(value), p);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);
        }
        private int[] barPalette(Day d, double v) {
            if (kind.equals("sounds")) {
                if (v <= 0) return new int[] {0xff4ade80, 0xff10b981};
                if (v <= 5) return new int[] {0xfffcd34d, 0xfff59e0b};
                return new int[] {0xfffb7185, 0xffe11d48};
            }
            double hours = d.duration / 3600000.0;
            if (hours < 6) return new int[] {0xfffb7185, 0xffe11d48};
            if (hours < 7) return new int[] {0xfffcd34d, 0xfff59e0b};
            return new int[] {0xff4ade80, 0xff10b981};
        }
        private int withAlpha(int rgb, float alpha) {
            int a8 = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
            return (a8 << 24) | (rgb & 0x00ffffff);
        }
        @Override
        protected void onDraw(Canvas c) {
            left = ui.dp(5);
            right = getWidth() - ui.dp(kind.equals("timing") ? 46 : 29);
            top = ui.dp(14);
            bottom = getHeight() - ui.dp(25);
            slot = (right - left) / days;
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(ui.dp(10));
            p.setStrokeWidth(ui.dp(1));
            p.setTextAlign(Paint.Align.LEFT);
            for (double v : yTicks()) {
                p.setColor(0x14c4ccff);
                c.drawLine(left, y(v), right, y(v), p);
                p.setColor(UI.MUTED);
                String label = kind.equals("timing")
                    ? UI.clock(((int) Math.round(v * 60) % 1440 + 1440) % 1440)
                    : ((int) Math.round(v)) + (kind.equals("duration") ? "h" : "");
                c.drawText(label, right + ui.dp(6), y(v) + ui.dp(3), p);
            }

            if (kind.equals("timing") && a.prefs.getBoolean("goal", false)) {
                float yG1 = y(bedGoal), yG2 = y(wakeGoal);
                p.setAlpha(255);
                p.setShader(new LinearGradient(0, yG1, 0, yG2,
                    new int[] {0x1c7a6cff, 0x0d8b80ff, 0x1cffb347},
                    new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRoundRect(left, yG1, right, yG2, ui.dp(6), ui.dp(6), p);
                p.setShader(null);
                p.setStrokeWidth(ui.dp(0.9f));
                p.setColor(0x4d7a6cff);
                c.drawLine(left, yG1, right, yG1, p);
                p.setColor(0x4dffb347);
                c.drawLine(left, yG2, right, yG2, p);
                p.setAlpha(255);
            }

            if (kind.equals("rating")) {
                List<float[]> pts = new ArrayList<>();
                List<Integer> idxs = new ArrayList<>();
                for (int i = 0; i < days; i++) {
                    double v = value(data.get(i));
                    if (Double.isFinite(v)) {
                        pts.add(new float[] {left + (i + .5f) * slot, y(v)});
                        idxs.add(i);
                    }
                }
                if (Double.isFinite(average))
                    reference(c, average, 0x5ce0e7ff, true);
                if (pts.size() > 1) {
                    Path linePath = new Path();
                    linePath.moveTo(pts.get(0)[0], pts.get(0)[1]);
                    for (int k = 0; k < pts.size() - 1; k++) {
                        float[] p0 = pts.get(k), p1 = pts.get(k + 1);
                        float mx = (p0[0] + p1[0]) / 2f;
                        linePath.cubicTo(mx, p0[1], mx, p1[1], p1[0], p1[1]);
                    }
                    float ext = ui.dp(days <= 7 ? 20 : 12);
                    float spanX0 = Math.max(left, pts.get(0)[0] - ext);
                    float spanX1 = Math.min(right, pts.get(pts.size() - 1)[0] + ext);
                    Path areaPath = new Path();
                    areaPath.moveTo(spanX0, pts.get(0)[1]);
                    areaPath.lineTo(pts.get(0)[0], pts.get(0)[1]);
                    for (int k = 0; k < pts.size() - 1; k++) {
                        float[] p0 = pts.get(k), p1 = pts.get(k + 1);
                        float mx = (p0[0] + p1[0]) / 2f;
                        areaPath.cubicTo(mx, p0[1], mx, p1[1], p1[0], p1[1]);
                    }
                    areaPath.lineTo(spanX1, pts.get(pts.size() - 1)[1]);
                    areaPath.lineTo(spanX1, bottom);
                    areaPath.lineTo(spanX0, bottom);
                    areaPath.close();

                    int layer = c.saveLayer(left, top, right, bottom, null);
                    p.setAlpha(255);
                    p.setStyle(Paint.Style.FILL);
                    p.setShader(new LinearGradient(0, top, 0, bottom,
                        new int[] {0x57818cf8, 0x146366f1, 0x006366f1},
                        new float[] {0f, 0.75f, 1f}, Shader.TileMode.CLAMP));
                    c.drawPath(areaPath, p);
                    p.setAlpha(255);
                    p.setShader(new LinearGradient(spanX0, 0, spanX1, 0,
                        new int[] {0x00ffffff, 0xffffffff, 0xffffffff, 0x00ffffff},
                        new float[] {0f, 0.14f, 0.86f, 1f}, Shader.TileMode.CLAMP));
                    p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                    c.drawRect(left, top, right, bottom, p);
                    p.setXfermode(null);
                    p.setShader(null);
                    c.restoreToCount(layer);

                    p.setAlpha(255);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(ui.dp(2.4f));
                    p.setStrokeCap(Paint.Cap.ROUND);
                    p.setStrokeJoin(Paint.Join.ROUND);
                    p.setShadowLayer(ui.dp(4), 0, ui.dp(1), 0x6b818cf8);
                    p.setShader(new LinearGradient(pts.get(0)[0], 0, pts.get(pts.size() - 1)[0], 0,
                        new int[] {0xb86366f1, 0xff818cf8, 0xffa5b4fc, 0xb8818cf8},
                        new float[] {0f, 0.18f, 0.82f, 1f}, Shader.TileMode.CLAMP));
                    c.drawPath(linePath, p);
                    p.clearShadowLayer();
                    p.setShader(null);
                    p.setStyle(Paint.Style.FILL);
                }
                for (int k = 0; k < pts.size(); k++) {
                    int idx = idxs.get(k);
                    float px = pts.get(k)[0], py = pts.get(k)[1];
                    boolean active = selectedChart.equals(kind) && selected == idx;
                    boolean dimmed = selectedChart.equals(kind) && selected >= 0 && !active;
                    float rad = ui.dp(days <= 7 ? (active ? 5.5f : 4.0f) : (active ? 4.5f : 2.6f));
                    float alphaMul = dimmed ? 0.35f : 1f;
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(withAlpha(0xff818cf8, (active ? 0.28f : 0.14f) * alphaMul));
                    c.drawCircle(px, py, rad + ui.dp(4), p);
                    p.setColor(withAlpha(0xff0c0e18, alphaMul));
                    c.drawCircle(px, py, rad, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(ui.dp(2));
                    p.setColor(withAlpha(0xff818cf8, alphaMul));
                    c.drawCircle(px, py, rad, p);
                    p.setStyle(Paint.Style.FILL);
                }
                for (int i = 0; i < days; i++) {
                    if (days == 7 || i % 5 == 0 || i == days - 1) {
                        float x = left + (i + .5f) * slot;
                        p.setColor(selectedChart.equals(kind) && selected == i ? 0xffe0e7ff : UI.MUTED);
                        p.setTextAlign(Paint.Align.CENTER);
                        c.drawText("" + data.get(i).date.getDayOfMonth(), x, bottom + ui.dp(16), p);
                    }
                }
                return;
            }

            float barHalf = days <= 7 ? Math.min(ui.dp(14), slot * 0.28f) : Math.max(ui.dp(2.2f), slot * 0.31f);
            float pillHalf = days <= 7 ? Math.min(ui.dp(8), slot * 0.24f) : Math.max(ui.dp(2.2f), slot * 0.28f);
            float topR = ui.dp(days <= 7 ? 7 : 3);
            for (int i = 0; i < days; i++) {
                Day d = data.get(i);
                float x = left + (i + .5f) * slot;
                double v = value(d);
                boolean dimmed = selectedChart.equals(kind) && selected >= 0 && selected != i;
                float alphaMul = dimmed ? 0.32f : 1f;
                if (kind.equals("timing")) {
                    for (Night n : d.nights) {
                        float y1 = y(timing(n.start, d.date));
                        float y2 = Math.max(y1 + ui.dp(8), y(timing(n.end, d.date)));
                        p.setAlpha(255);
                        p.setShader(new LinearGradient(0, y1, 0, y2,
                            new int[] {
                                withAlpha(0xff7a6cff, 0.95f * alphaMul),
                                withAlpha(0xff8b80ff, 0.72f * alphaMul),
                                withAlpha(0xffffb347, 0.88f * alphaMul)
                            },
                            new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                        c.drawRoundRect(x - pillHalf, y1, x + pillHalf, y2, pillHalf, pillHalf, p);
                        p.setShader(null);
                    }
                } else if (Double.isFinite(v)) {
                    int[] pal = barPalette(d, v);
                    if (v == 0) {
                        p.setColor(withAlpha(pal[0], alphaMul));
                        c.drawCircle(x, bottom, Math.min(ui.dp(3), slot * .32f), p);
                    } else {
                        float barTop = y(v);
                        float h = Math.max(ui.dp(4), bottom - barTop);
                        float r = Math.min(topR, h / 2f);
                        Path barPath = new Path();
                        barPath.addRoundRect(x - barHalf, barTop, x + barHalf, bottom,
                            new float[] {r, r, r, r, 0, 0, 0, 0}, Path.Direction.CW);
                        p.setAlpha(255);
                        p.setShader(new LinearGradient(0, barTop, 0, bottom,
                            new int[] {
                                withAlpha(pal[0], 0.98f * alphaMul),
                                withAlpha(pal[1], 0.72f * alphaMul),
                                withAlpha(pal[1], 0.18f * alphaMul)
                            },
                            new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                        c.drawPath(barPath, p);
                        p.setShader(null);
                        p.setStrokeWidth(ui.dp(days <= 7 ? 1.2f : 0.8f));
                        p.setColor(withAlpha(0xffffffff, 0.42f * alphaMul));
                        c.drawLine(x - barHalf + r * 0.7f, barTop + ui.dp(0.8f),
                            x + barHalf - r * 0.7f, barTop + ui.dp(0.8f), p);
                        p.setAlpha(255);
                    }
                }
                if (days == 7 || i % 5 == 0 || i == days - 1) {
                    p.setColor(selectedChart.equals(kind) && selected == i ? 0xffe0e7ff : UI.MUTED);
                    p.setTextAlign(Paint.Align.CENTER);
                    c.drawText("" + d.date.getDayOfMonth(), x, bottom + ui.dp(16), p);
                }
            }
            if (Double.isFinite(average))
                reference(c, average, 0x6be0e7ff, true);
            if (kind.equals("timing")) {
                if (Double.isFinite(bedAverage))
                    reference(c, bedAverage, 0xbfa5b4fc, true);
                if (Double.isFinite(wakeAverage))
                    reference(c, wakeAverage, 0xbffcd34d, true);
            }
        }
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getAction() == MotionEvent.ACTION_UP && slot > 0) {
                int tapped = Math.max(0, Math.min(days - 1, (int) ((ev.getX() - left) / slot)));
                if (selectedChart.equals(kind) && selected == tapped) {
                    selected = -1;
                    selectedChart = "";
                } else {
                    selected = tapped;
                    selectedChart = kind;
                }
                performClick();
                a.render(true);
            }
            return true;
        }
        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
    }
}
