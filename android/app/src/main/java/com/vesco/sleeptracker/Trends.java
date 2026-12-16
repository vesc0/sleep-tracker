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
            "Duration uses recorded time with microphone gaps removed. The dashed line shows the average "
                + "across tracked nights. Under 6 hours is red, 6 to under 7 is yellow, and 7 or more is "
                  + "green.");
        long avg = total / tracked;
        averageRow(c, "Avg. · " + tracked + "/" + days + " nights", Night.durationText(avg),
            UI.durationColor(avg), 26, 10);
        chart(c, all, "duration", avg / 3600000.0);
        links(c, all, "duration");
        String[] sounds = {"All sounds", "Snoring", "Sleep talking", "Coughing"};
        c = section(body, "Nighttime sounds",
            "Counts use analyzed nights where the selected sound was enabled or labeled. Dismissed clips are "
                + "excluded. Green means zero episodes, yellow means one to five, and red means six or "
                  + "more.",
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
            "Ratings come from your morning check-in. Only rated nights count toward the average.");
        if (rated > 0) {
            double value = ratings / rated;
            averageRow(c, "Avg. · " + rated + " rated nights",
                String.format(Locale.getDefault(), "%.1f", value), UI.ratingColor(value), 26, 8);
            chart(c, all, "rating", Double.NaN);
        } else
            ui.line(c, "Add a sleep rating to chart how rested you feel.", 14, UI.MUTED, false, 10);
        c = section(body, "Bedtime consistency",
            "Each night begins at noon. The dots mark each session’s start and end in local time. Solid "
                + "lines show your goals and dashed lines show average bedtime and wake-up times.");
        Double averageBedtime = averageTiming(all, true);
        Double averageWake = averageTiming(all, false);
        if (averageBedtime != null || averageWake != null) {
            LinearLayout averages = ui.row();
            ui.add(c, averages, 8);
            averages.addView(ui.text("Avg.", 14, UI.MUTED, false));
            if (averageBedtime != null)
                ui.weighted(averages, timingSummary("●", "Bedtime", averageBedtime, UI.ACCENT));
            if (averageWake != null)
                ui.weighted(averages, timingSummary("◆", "Wake-up", averageWake, UI.MINT));
        }
        boolean enabled = a.prefs.getBoolean("goal", false);
        chart(c, all, "timing", Double.NaN);
        c = section(body, "Compare tags",
            "Compare checked-in nights with and without a tag. Duration uses tracked sessions, rates use "
                + "analyzed audio, and ratings use your check-ins.");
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
    private LinearLayout timingSummary(String symbol, String label, double hour, int color) {
        LinearLayout item = ui.row();
        TextView marker = ui.text(symbol, 16, color, true);
        item.addView(marker);
        TextView title = ui.text(" " + label + " ", 13, color, false);
        item.addView(title);
        item.addView(ui.text(timeText(hour), 14, UI.TEXT, true));
        return item;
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
            TextView filterButton = ui.text(filter < 0 ? "Filter  ▾" : "Filtered  ▾", 13,
                filter < 0 ? UI.MUTED : UI.ACCENT, true);
            ui.pad(filterButton, 6, 8);
            filterButton.setContentDescription("Filter nighttime sounds");
            filterButton.setOnClickListener(v -> headerAction.run());
            header.addView(filterButton);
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
        List<Double> rateWith = new ArrayList<>(), rateWithout = new ArrayList<>();
        List<Double> ratingWith = new ArrayList<>(), ratingWithout = new ArrayList<>();
        for (Day day : with) {
            if (day.duration > 0) durationWith.add((double) day.duration);
            if (day.analyzedMs > 0) rateWith.add(day.count(-1) * 3600000 / day.analyzedMs);
            if (day.ratings > 0) ratingWith.add(day.rating());
        }
        for (Day day : without) {
            if (day.duration > 0) durationWithout.add((double) day.duration);
            if (day.analyzedMs > 0) rateWithout.add(day.count(-1) * 3600000 / day.analyzedMs);
            if (day.ratings > 0) ratingWithout.add(day.rating());
        }
        comparisonRow(c, "Sleep duration", durationWith, durationWithout, "nights", "duration");
        divider(c);
        comparisonRow(c, "Episodes/hr", rateWith, rateWithout, "analyzed", "rate");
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
            case "rate":
                text = String.format(Locale.getDefault(), "%.2f", mean);
                color = mean == 0 ? UI.GREEN : mean <= .625 ? UI.AMBER : UI.RED;
                break;
            default:
                text = String.format(Locale.getDefault(), "%.1f", mean);
                color = UI.ratingColor(mean);
        }
        TextView value = ui.text(text, 16, color, true);
        value.setGravity(Gravity.CENTER);
        cell.addView(value);
        TextView count = ui.text(values.size() + " " + countLabel, 12, UI.MUTED, false);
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
            ui.text(d.date.format(DateTimeFormatter.ofPattern("EEE, MMM d")), 15, UI.TEXT, true));
        TextView close = ui.text("×", 22, UI.MUTED, true);
        close.setContentDescription("Close selected night details");
        close.setOnClickListener(v -> {
            selected = -1;
            selectedChart = "";
            a.render(true);
        });
        heading.addView(close);
        if (d.nights.isEmpty())
            ui.line(c, "No session recorded", 14, UI.MUTED, false, 5);
        for (Night n : d.nights)
            ui.action(c, Night.format(n.start, "HH:mm") + " – " + Night.format(n.end, "HH:mm") + "   ›",
                () -> a.open(n.id));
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
                min = 1;
                max = 5;
            } else
                max = Math.ceil(max);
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
        float y(double v) {
            return (float) (bottom - (v - min) / (max - min) * (bottom - top));
        }
        void reference(Canvas c, double value, int color, boolean dashed) {
            p.setColor(color);
            p.setPathEffect(dashed ? new DashPathEffect(new float[] {ui.dp(4), ui.dp(4)}, 0) : null);
            c.drawLine(left, y(value), right, y(value), p);
            p.setPathEffect(null);
        }
        @Override
        protected void onDraw(Canvas c) {
            left = ui.dp(kind.equals("timing") ? 42 : 27);
            right = getWidth() - ui.dp(5);
            top = ui.dp(17);
            bottom = getHeight() - ui.dp(27);
            slot = (right - left) / days;
            p.setTextSize(ui.dp(10));
            p.setStrokeWidth(ui.dp(1));
            p.setTextAlign(Paint.Align.RIGHT);
            int ticks = kind.equals("sounds") ? (int) Math.min(4, max) : 4;
            for (int j = 0; j <= ticks; j++) {
                double v = min + (max - min) * j / ticks;
                if (kind.equals("sounds"))
                    v = Math.round(v);
                p.setColor(UI.SOFT);
                c.drawLine(left, y(v), right, y(v), p);
                p.setColor(UI.MUTED);
                String label = kind.equals("timing")
                    ? UI.clock((int) Math.round(v * 60) % 1440)
                    : String.format(Locale.getDefault(), v == Math.rint(v) ? "%.0f" : "%.1f", v)
                        + (kind.equals("duration") ? "h" : "");
                c.drawText(label, left - ui.dp(4), y(v) + ui.dp(3), p);
            }
            float prevX = -1, prevY = 0;
            for (int i = 0; i < days; i++) {
                Day d = data.get(i);
                float x = left + (i + .5f) * slot;
                double v = value(d);
                if (kind.equals("timing")) {
                    for (Night n : d.nights) {
                        p.setColor(UI.ACCENT);
                        c.drawCircle(x, y(timing(n.start, d.date)), ui.dp(3), p);
                        p.setColor(UI.MINT);
                        c.save();
                        float ey = y(timing(n.end, d.date));
                        c.rotate(45, x, ey);
                        float r = ui.dp(2.5f);
                        c.drawRect(x - r, ey - r, x + r, ey + r, p);
                        c.restore();
                    }
                } else if (Double.isFinite(v)) {
                    if (kind.equals("rating")) {
                        if (prevX >= 0) {
                            p.setColor(UI.ACCENT);
                            c.drawLine(prevX, prevY, x, y(v), p);
                        }
                        p.setColor(UI.ratingColor(v));
                        c.drawCircle(x, y(v), ui.dp(3), p);
                        prevX = x;
                        prevY = y(v);
                    } else {
                        p.setColor(
                            kind.equals("sounds") ? UI.countColor((int) v) : UI.durationColor(d.duration));
                        if (selectedChart.equals(kind) && selected >= 0 && selected != i)
                            p.setAlpha(125);
                        if (v == 0)
                            c.drawCircle(x, bottom, Math.min(ui.dp(3), slot * .35f), p);
                        else
                            c.drawRoundRect(
                                x - slot * .32f, y(v), x + slot * .32f, bottom, ui.dp(2), ui.dp(2), p);
                        p.setAlpha(255);
                    }
                }
                if (days == 7 || i % 5 == 0 || i == days - 1) {
                    p.setColor(UI.MUTED);
                    p.setTextAlign(Paint.Align.CENTER);
                    c.drawText("" + d.date.getDayOfMonth(), x, bottom + ui.dp(16), p);
                }
            }
            if (Double.isFinite(average))
                reference(c, average, UI.MUTED, true);
            if (kind.equals("timing") && a.prefs.getBoolean("goal", false)) {
                reference(c, bedGoal, UI.ACCENT, false);
                reference(c, wakeGoal, UI.MINT, false);
            }
            if (kind.equals("timing")) {
                if (Double.isFinite(bedAverage))
                    reference(c, bedAverage, UI.ACCENT, true);
                if (Double.isFinite(wakeAverage))
                    reference(c, wakeAverage, UI.MINT, true);
            }
        }
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!kind.equals("duration") && !kind.equals("sounds"))
                return false;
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
