package com.vesco.sleeptracker;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.Locale;

final class UI {
    static final int BG = 0xff090b13, CARD = 0xff171c2b, GLASS = 0x6b191e30, SOFT = 0xff282e43, ACCENT = 0xffc4ccff,
                     TEXT = 0xfff4f3fc, MUTED = 0xffa8b3cc, GREEN = 0xff6cdb9d, AMBER = 0xffffd477,
                     RED = 0xffff858b, MINT = 0xff60e3cc;
    final Activity a;
    UI(Activity a) {
        this.a = a;
    }
    int dp(float v) {
        return Math.round(a.getResources().getDisplayMetrics().density * v);
    }
    GradientDrawable bg(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }
    GradientDrawable glassBg(int radius) {
        GradientDrawable d = bg(GLASS, radius);
        d.setStroke(1, 0x12c4ccff);
        return d;
    }
    android.graphics.drawable.Drawable ambientBackground() {
        return new android.graphics.drawable.Drawable() {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            @Override
            public void draw(Canvas c) {
                Rect b = getBounds();
                float w = Math.max(1, b.width()), h = Math.max(1, b.height());
                c.drawColor(BG);
                drawGlow(c, w * .18f, h * .10f, w * 1.15f, 0x1d4473, 0.52f);
                drawGlow(c, w * .88f, h * .16f, w * 1.10f, 0x472578, 0.48f);
                drawGlow(c, w * .48f, h * .44f, w * 1.05f, 0x1f3068, 0.34f);
                drawGlow(c, w * .18f, h * .82f, w * 1.00f, 0x332066, 0.28f);
            }
            private void drawGlow(Canvas c, float cx, float cy, float r, int rgb, float alpha) {
                int[] colors = {
                    withAlpha(rgb, alpha),
                    withAlpha(rgb, alpha * 0.68f),
                    withAlpha(rgb, alpha * 0.30f),
                    withAlpha(rgb, alpha * 0.08f),
                    rgb & 0x00ffffff
                };
                p.setShader(new RadialGradient(cx, cy, r, colors,
                    new float[] {0f, .32f, .65f, .85f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, r, p);
                p.setShader(null);
            }
            private int withAlpha(int rgb, float alpha) {
                int a = Math.max(0, Math.min(255, Math.round(alpha * 255)));
                return (a << 24) | (rgb & 0x00ffffff);
            }
            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        };
    }
    LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    LinearLayout row() {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    void pad(View v, int x, int y) {
        v.setPadding(dp(x), dp(y), dp(x), dp(y));
    }
    LinearLayout card(LinearLayout parent) {
        LinearLayout c = column();
        c.setBackground(glassBg(19));
        pad(c, 16, 15);
        add(parent, c, 12);
        return c;
    }
    void add(LinearLayout p, View v, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(top);
        p.addView(v, lp);
    }
    void weighted(LinearLayout row, View v) {
        row.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
    }
    TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return t;
    }
    TextView line(LinearLayout p, String s, int size, int color, boolean bold, int gap) {
        TextView t = text(s, size, color, bold);
        add(p, t, gap);
        return t;
    }
    TextView center(LinearLayout p, String s, int size, int color, boolean bold, int gap) {
        TextView t = line(p, s, size, color, bold, gap);
        t.setGravity(Gravity.CENTER);
        return t;
    }
    /** Add a vertically and horizontally centered empty-state message block. */
    void empty(LinearLayout parent, String title, String subtitle) {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER);
        pad(box, 0, 24);
        center(box, title, 22, TEXT, true, 0);
        if (subtitle != null && !subtitle.isEmpty())
            center(box, subtitle, 16, MUTED, false, 10);
        parent.addView(box, new LinearLayout.LayoutParams(-1, -2, 1));
    }
    Button button(String s, boolean primary, Runnable run) {
        Button b = new Button(a);
        b.setText(s);
        b.setTextSize(primary ? 17 : 15);
        b.setAllCaps(false);
        b.setTextColor(primary ? BG : ACCENT);
        b.setTypeface(Typeface.create("sans-serif-medium", 0));
        b.setBackground(bg(primary ? ACCENT : SOFT, primary ? 18 : 12));
        b.setMinHeight(dp(primary ? 56 : 44));
        b.setMinimumHeight(dp(primary ? 56 : 44));
        pad(b, 12, 8);
        b.setOnClickListener(v -> run.run());
        return b;
    }
    Button action(LinearLayout p, String s, Runnable run) {
        Button b = button(s, false, run);
        add(p, b, 9);
        return b;
    }
    View rowAction(LinearLayout parent, String title, String value, Runnable run) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(48));
        TextView label = text(title, 16, TEXT, false);
        weighted(row, label);
        if (!value.isEmpty())
            row.addView(text(value, 16, ACCENT, false));
        TextView chevron = text("›", 24, MUTED, false);
        pad(chevron, 6, 0);
        row.addView(chevron);
        row.setOnClickListener(v -> run.run());
        row.setFocusable(true);
        add(parent, row, 0);
        return row;
    }
    void enable(View v, boolean enabled) {
        v.setEnabled(enabled);
        v.setAlpha(enabled ? 1f : .5f);
    }
    void toggle(LinearLayout p, String title, boolean value, java.util.function.Consumer<Boolean> change) {
        Switch sw = new Switch(a);
        sw.setChecked(value);
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[] {TEXT, TEXT}));
        sw.setTrackTintList(new ColorStateList(states, new int[] {ACCENT, SOFT}));
        sw.setMinimumHeight(dp(36));
        sw.setContentDescription(title);
        LinearLayout row = row();
        row.setMinimumHeight(dp(48));
        weighted(row, text(title, 16, TEXT, false));
        row.addView(sw);
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        row.setFocusable(true);
        add(p, row, 0);
        sw.setOnCheckedChangeListener((b, on) -> change.accept(on));
    }
    void chooser(String title, String[] choices, int selected, java.util.function.IntConsumer onSelect) {
        AlertDialog dialog = new AlertDialog.Builder(a)
            .setTitle(title)
            .setSingleChoiceItems(choices, selected,
                (d, index) -> {
                    d.dismiss();
                    onSelect.accept(index);
                })
            .setNegativeButton("Cancel", null)
            .create();
        dialog.show();
        styleDialog(dialog);
    }
    void confirm(String title, String message, String positive, Runnable yes) {
        confirm(title, message, positive, false, yes);
    }
    void confirm(String title, String message, String positive, boolean destructive, Runnable yes) {
        AlertDialog dialog = new AlertDialog.Builder(a)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(positive, (d, w) -> yes.run())
            .create();
        dialog.show();
        styleDialog(dialog, destructive);
    }
    void info(String title, String message) {
        AlertDialog dialog =
            new AlertDialog.Builder(a).setTitle(title).setMessage(message).setPositiveButton("OK", null).create();
        dialog.show();
        styleDialog(dialog);
    }
    void styleDialog(AlertDialog dialog) {
        styleDialog(dialog, false);
    }
    void styleDialog(AlertDialog dialog, boolean destructive) {
        Window window = dialog.getWindow();
        if (window != null)
            window.setBackgroundDrawable(bg(CARD, 22));
        TextView title = dialog.findViewById(android.R.id.title);
        if (title != null)
            title.setTextColor(TEXT);
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null)
            message.setTextColor(MUTED);
        for (int which : new int[] {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE,
                 AlertDialog.BUTTON_NEUTRAL}) {
            Button button = dialog.getButton(which);
            if (button != null) {
                button.setAllCaps(false);
                button.setTextColor(which == AlertDialog.BUTTON_NEGATIVE ? MUTED
                    : which == AlertDialog.BUTTON_POSITIVE && destructive ? RED : ACCENT);
            }
        }
    }
    void timePicker(int minutes, java.util.function.IntConsumer save) {
        new TimePickerDialog(a,
            (v, h, m)
                -> save.accept(h * 60 + m),
            minutes / 60, minutes % 60, android.text.format.DateFormat.is24HourFormat(a))
            .show();
    }
    static String clock(int minutes) {
        return String.format(Locale.getDefault(), "%02d:%02d", minutes / 60, minutes % 60);
    }
    static int durationColor(long ms) {
        return ms < 21600000 ? RED : ms < 25200000 ? AMBER : GREEN;
    }
    static int countColor(int n) {
        return n == 0 ? GREEN : n <= 5 ? AMBER : RED;
    }
    static int ratingColor(double n) {
        return Math.round(n) <= 2 ? RED : Math.round(n) == 3 ? AMBER : GREEN;
    }
    static String db(double powerDb) {
        return Math.round(powerDb) + " dBFS";
    }
    static class Glyph extends View {
        final String name;
        final int color;
        final Paint p = new Paint(1);
        Glyph(Context c, String name, int color) {
            super(c);
            this.name = name;
            this.color = color;
        }
        @Override
        protected void onDraw(Canvas canvas) {
            float unit = Math.min(getWidth(), getHeight()) / 24f;
            canvas.translate((getWidth() - 24 * unit) / 2, (getHeight() - 24 * unit) / 2);
            canvas.scale(unit, unit);
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.65f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            switch (name) {
                case "History":
                    canvas.drawCircle(12, 12, 8.4f, p);
                    canvas.drawLine(12, 7, 12, 12, p);
                    canvas.drawLine(12, 12, 16, 14, p);
                    break;
                case "Trends":
                    for (int i = 0; i < 3; i++)
                        canvas.drawRoundRect(3 + i * 6, 13 - i * 4, 6 + i * 6, 20, 1, 1, p);
                    break;
                case "Settings":
                    Path gear = new Path();
                    for (int i = 0; i < 32; i++) {
                        double angle = Math.PI * i / 16;
                        float r = i % 4 < 2 ? 9.4f : 7.4f;
                        float x = 12 + r * (float) Math.cos(angle), y = 12 + r * (float) Math.sin(angle);
                        if (i == 0)
                            gear.moveTo(x, y);
                        else
                            gear.lineTo(x, y);
                    }
                    gear.close();
                    canvas.drawPath(gear, p);
                    canvas.drawCircle(12, 12, 3, p);
                    break;
                case "Wave":
                    for (int i = 0; i < 5; i++) {
                        float h = new float[] {3, 6, 9, 5, 2}[i];
                        canvas.drawLine(3 + i * 4.5f, 12 - h, 3 + i * 4.5f, 12 + h, p);
                    }
                    break;
                case "Play":
                    p.setStyle(Paint.Style.FILL_AND_STROKE);
                    Path play = new Path();
                    play.moveTo(8, 5.5f);
                    play.lineTo(18.5f, 12);
                    play.lineTo(8, 18.5f);
                    play.close();
                    canvas.drawPath(play, p);
                    break;
                case "Pause":
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(7, 5.5f, 10.5f, 18.5f, 1, 1, p);
                    canvas.drawRoundRect(13.5f, 5.5f, 17, 18.5f, 1, 1, p);
                    break;
                case "Stop":
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(6.5f, 6.5f, 17.5f, 17.5f, 1.5f, 1.5f, p);
                    break;
                case "More":
                    p.setStyle(Paint.Style.FILL);
                    for (float cx : new float[] {7f, 12f, 17f})
                        canvas.drawCircle(cx, 12f, 1.4f, p);
                    break;
                case "Bed":
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawRect(3, 5, 5, 19, p);
                    canvas.drawCircle(8.5f, 10.5f, 2.2f, p);
                    canvas.drawRoundRect(12, 8, 21, 13, 2, 2, p);
                    canvas.drawRect(3, 13.5f, 21, 16.5f, p);
                    canvas.drawRect(19, 16, 21, 19, p);
                    break;
                case "Alarm":
                    canvas.drawCircle(12, 13, 7f, p);
                    canvas.drawLine(4, 7, 7, 4, p);
                    canvas.drawLine(17, 4, 20, 7, p);
                    canvas.drawLine(7.5f, 19, 6, 21, p);
                    canvas.drawLine(16.5f, 19, 18, 21, p);
                    canvas.drawLine(12, 9.5f, 12, 13, p);
                    canvas.drawLine(12, 13, 15, 14.5f, p);
                    break;
                case "Sunrise":
                    canvas.drawArc(new RectF(7, 11, 17, 21), 180, 180, false, p);
                    canvas.drawLine(3, 16.5f, 21, 16.5f, p);
                    canvas.drawLine(6.5f, 19.5f, 17.5f, 19.5f, p);
                    canvas.drawLine(12, 5, 12, 8, p);
                    canvas.drawLine(6.5f, 7.5f, 8.5f, 9.5f, p);
                    canvas.drawLine(17.5f, 7.5f, 15.5f, 9.5f, p);
                    canvas.drawLine(4, 13, 6, 13, p);
                    canvas.drawLine(18, 13, 20, 13, p);
                    break;
                case "Pencil":
                    p.setStrokeWidth(2f);
                    Path pen = new Path();
                    pen.moveTo(16.5f, 3.5f);
                    pen.lineTo(20.5f, 7.5f);
                    pen.lineTo(8.5f, 19.5f);
                    pen.lineTo(4f, 20f);
                    pen.lineTo(4.5f, 15.5f);
                    pen.close();
                    canvas.drawPath(pen, p);
                    canvas.drawLine(14f, 6f, 18f, 10f, p);
                    break;
                case "Tag":
                    Path tag = new Path();
                    tag.moveTo(4f, 4f);
                    tag.lineTo(11.5f, 4f);
                    tag.lineTo(20f, 12.5f);
                    tag.lineTo(12.5f, 20f);
                    tag.lineTo(4f, 11.5f);
                    tag.close();
                    canvas.drawPath(tag, p);
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(8.5f, 8.5f, 1.3f, p);
                    break;
                case "Note":
                    canvas.drawRoundRect(5f, 3.5f, 19f, 20.5f, 2f, 2f, p);
                    canvas.drawLine(8.5f, 8.5f, 15.5f, 8.5f, p);
                    canvas.drawLine(8.5f, 12f, 15.5f, 12f, p);
                    canvas.drawLine(8.5f, 15.5f, 12.5f, 15.5f, p);
                    break;
                case "Calendar":
                    canvas.drawRoundRect(4f, 5.5f, 20f, 20f, 2f, 2f, p);
                    canvas.drawLine(4f, 10f, 20f, 10f, p);
                    canvas.drawLine(8.5f, 3.5f, 8.5f, 7f, p);
                    canvas.drawLine(15.5f, 3.5f, 15.5f, 7f, p);
                    break;
                case "Filter":
                    canvas.drawCircle(12f, 12f, 9f, p);
                    canvas.drawLine(7.5f, 9f, 16.5f, 9f, p);
                    canvas.drawLine(9f, 12f, 15f, 12f, p);
                    canvas.drawLine(10.5f, 15f, 13.5f, 15f, p);
                    break;
                case "FilterFilled":
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12f, 12f, 9f, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setColor(BG);
                    canvas.drawLine(7.5f, 9f, 16.5f, 9f, p);
                    canvas.drawLine(9f, 12f, 15f, 12f, p);
                    canvas.drawLine(10.5f, 15f, 13.5f, 15f, p);
                    break;
                default:
                    Path moon = new Path();
                    moon.moveTo(15, 3);
                    moon.cubicTo(3, 3, 1, 17, 10, 20);
                    moon.cubicTo(16, 23, 21, 18, 21, 15);
                    moon.cubicTo(11, 18, 7, 8, 15, 3);
                    moon.close();
                    canvas.drawPath(moon, p);
                    canvas.drawLine(19, 2, 19, 7, p);
                    canvas.drawLine(16.5f, 4.5f, 21.5f, 4.5f, p);
            }
        }
    }
    FrameLayout iconButton(String glyph, int color, int background, String description, Runnable run) {
        FrameLayout box = new FrameLayout(a);
        box.setBackground(bg(background, 12));
        box.setContentDescription(description);
        box.setFocusable(true);
        box.setClickable(true);
        box.setOnClickListener(v -> run.run());
        Glyph icon = new Glyph(a, glyph, color);
        box.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        return box;
    }
    static class MoonMark extends View {
        private final int color;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        MoonMark(Context context, int color) {
            super(context);
            this.color = color;
        }
        @Override
        protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight());
            canvas.save();
            canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
            canvas.scale(size, size);
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
            Path moon = new Path();
            moon.moveTo(.33f, .07f);
            moon.quadTo(.06f, .92f, .95f, .79f);
            moon.cubicTo(.45f, 1.39f, -.44f, .58f, .33f, .07f);
            moon.moveTo(.85f, 0);
            moon.quadTo(.86f, .14f, 1, .15f);
            moon.quadTo(.86f, .16f, .85f, .30f);
            moon.quadTo(.84f, .16f, .70f, .15f);
            moon.quadTo(.84f, .14f, .85f, 0);
            canvas.drawPath(moon, paint);
            canvas.restore();
        }
    }
    View dial(boolean active, boolean paused, boolean goal, int bed, int wake, Integer alarmMinutes, View center,
              Runnable onTap, java.util.function.IntConsumer onAlarmChanged) {
        boolean listening = active && !paused;
        int[] alarmTarget = {alarmMinutes == null ? -1 : alarmMinutes};
        FrameLayout f = new FrameLayout(a);
        View rings = new View(a) {
            final Paint p = new Paint(1);
            @Override
            protected void onDraw(Canvas c) {
                float u = Math.min(getWidth(), getHeight()) / 304f;
                c.translate(getWidth() / 2f, getHeight() / 2f);
                c.scale(u, u);
                p.setStyle(Paint.Style.FILL);
                p.setShader(new RadialGradient(0, 0, 152, 0x1ac4ccff, 0x40090b13, Shader.TileMode.CLAMP));
                c.drawCircle(0, 0, 152, p);
                p.setShader(null);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.2f);
                p.setColor(Color.argb(listening ? 230 : 97, 196, 204, 255));
                if (listening)
                    p.setShadowLayer(5, 0, 0, ACCENT);
                c.drawCircle(0, 0, 152, p);
                p.clearShadowLayer();
                p.setColor(0x1ac4ccff);
                for (float scale : new float[] {.42f, .56f})
                    c.drawCircle(0, 0, 152 * scale, p);
                p.setStrokeCap(Paint.Cap.ROUND);
                for (int tick = 0; tick < 120; tick++) {
                    boolean major = tick % 5 == 0;
                    float length = major ? 7 : 4;
                    p.setColor(Color.argb(major ? 230 : 115, 196, 204, 255));
                    p.setStrokeWidth(major ? 1.5f : 1f);
                    c.save();
                    c.rotate(tick * 3f);
                    float outer = -152 + 3;
                    c.drawLine(0, outer, 0, outer + length, p);
                    c.restore();
                }
                if (goal) {
                    goalTick(c, bed, 0xff7a6cff);
                    goalTick(c, wake, 0xffffb347);
                }
                boolean is24 = android.text.format.DateFormat.is24HourFormat(a);
                p.setStyle(Paint.Style.FILL);
                p.setColor(TEXT);
                p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
                for (int hour : new int[] {0, 6, 12, 18}) {
                    double angle = hour * Math.PI / 12;
                    float x = (float) (Math.sin(angle) * 304 * .418);
                    float y = (float) (-Math.cos(angle) * 304 * .418);
                    drawHourLabel(c, p, hour, x, y, is24);
                }
                if (alarmTarget[0] >= 0) {
                    java.util.Calendar now = java.util.Calendar.getInstance();
                    int current = now.get(java.util.Calendar.HOUR_OF_DAY) * 60
                        + now.get(java.util.Calendar.MINUTE);
                    int target = alarmTarget[0];
                    int remaining = (target - current + 1440) % 1440;
                    float inset = 304 * .148f;
                    float width = 304 * .038f;
                    float radius = 152 - inset - width / 2;
                    RectF arc = new RectF(-radius, -radius, radius, radius);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(width);
                    p.setStrokeCap(Paint.Cap.BUTT);
                    p.setColor(Color.argb(43, 196, 204, 255));
                    c.drawCircle(0, 0, radius, p);
                    p.setColor(ACCENT);
                    c.drawArc(arc, current / 4f - 90, remaining / 1440f * 360, false, p);
                    targetMarker(c, current, 0xff5b6cff, true, inset);
                    targetMarker(c, target, 0xfff2d29b, false, inset);
                }
            }
            private void goalTick(Canvas c, int minutes, int color) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(color);
                p.setStrokeWidth(2.8f);
                c.save();
                c.rotate(minutes / 4f);
                float outer = -152 + 2;
                c.drawLine(0, outer, 0, outer + 11, p);
                c.restore();
            }
            private void drawHourLabel(Canvas c, Paint p, int hour, float x, float y, boolean is24) {
                float mainSize = 304 * .055f;
                if (is24) {
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(mainSize);
                    Paint.FontMetrics metrics = p.getFontMetrics();
                    c.drawText(Integer.toString(hour), x, y - (metrics.ascent + metrics.descent) / 2, p);
                    return;
                }
                String num = hour % 12 == 0 ? "12" : Integer.toString(hour % 12);
                String period = hour < 12 ? " AM" : " PM";
                float subSize = 304 * .036f;
                p.setTextAlign(Paint.Align.LEFT);
                p.setTextSize(mainSize);
                float numW = p.measureText(num);
                Paint.FontMetrics metrics = p.getFontMetrics();
                float baseline = y - (metrics.ascent + metrics.descent) / 2;
                p.setTextSize(subSize);
                float subW = p.measureText(period);
                float startX = x - (numW + subW) / 2f;
                p.setTextSize(mainSize);
                c.drawText(num, startX, baseline, p);
                p.setTextSize(subSize);
                c.drawText(period, startX + numW, baseline, p);
            }
            private void targetMarker(Canvas c, int minutes, int color, boolean isMoon, float inset) {
                c.save();
                c.rotate(minutes / 4f);
                c.translate(0, -152 + inset);
                c.rotate(-minutes / 4f);       // keeps the icon upright

                p.setStyle(Paint.Style.FILL);
                p.setColor(color);
                c.drawCircle(0, 0, 14, p);    // colored badge

                c.scale(.75f, .75f);          // icon drawn on a 24x24 grid
                c.translate(-12, -12);
                p.setColor(Color.WHITE);

                if (isMoon) {
                    Path moon = new Path();
                    moon.moveTo(8f, 4f);
                    moon.cubicTo(3f, 8f, 4f, 18f, 13f, 19.5f);
                    moon.cubicTo(17.5f, 20f, 20.5f, 17f, 20.5f, 14.5f);
                    moon.cubicTo(13.5f, 16.5f, 10f, 9.5f, 14f, 4.5f);
                    moon.cubicTo(12f, 4f, 9.5f, 3.8f, 8f, 4f);
                    moon.close();
                    c.drawPath(moon, p);
                } else {
                    c.drawCircle(12, 13, 7.5f, p);           // clock face
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeCap(Paint.Cap.ROUND);
                    p.setStrokeWidth(2.2f);
                    c.drawLine(3.5f, 7, 7, 3.5f, p);         // bells
                    c.drawLine(17, 3.5f, 20.5f, 7, p);
                    c.drawLine(7.5f, 19, 6, 21, p);          // feet
                    c.drawLine(16.5f, 19, 18, 21, p);
                    p.setColor(color);
                    p.setStrokeWidth(1.8f);
                    c.drawLine(12, 9, 12, 13, p);            // hands
                    c.drawLine(12, 13, 15, 14.5f, p);
                }
                c.restore();
            }
        };
        rings.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        f.addView(rings);
        if (alarmMinutes != null && onAlarmChanged != null) {
            View handle = new View(a) {
                int minute = alarmMinutes;
                boolean dragging;
                @Override
                public boolean onTouchEvent(MotionEvent event) {
                    if (event.getAction() == MotionEvent.ACTION_DOWN) {
                        double[] point = markerPoint(minute);
                        if (Math.hypot(event.getX() - point[0], event.getY() - point[1]) > dp(30))
                            return false;
                        dragging = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        updateMinute(event.getX(), event.getY());
                        return true;
                    }
                    if (dragging && (event.getAction() == MotionEvent.ACTION_MOVE
                            || event.getAction() == MotionEvent.ACTION_UP)) {
                        updateMinute(event.getX(), event.getY());
                        if (event.getAction() == MotionEvent.ACTION_UP) {
                            dragging = false;
                            getParent().requestDisallowInterceptTouchEvent(false);
                        }
                        return true;
                    }
                    if (event.getAction() == MotionEvent.ACTION_CANCEL) {
                        dragging = false;
                        getParent().requestDisallowInterceptTouchEvent(false);
                        return true;
                    }
                    return false;
                }
                private double[] markerPoint(int value) {
                    float radius = Math.min(getWidth(), getHeight()) / 2f
                        - Math.min(getWidth(), getHeight()) * .148f;
                    double angle = Math.toRadians(value / 4.0 - 90);
                    return new double[] {getWidth() / 2.0 + Math.cos(angle) * radius,
                        getHeight() / 2.0 + Math.sin(angle) * radius};
                }
                private void updateMinute(float x, float y) {
                    double angle = Math.atan2(x - getWidth() / 2.0, getHeight() / 2.0 - y);
                    if (angle < 0)
                        angle += Math.PI * 2;
                    minute = (int) (Math.round(angle * 288 / (Math.PI * 2)) * 5) % 1440;
                    alarmTarget[0] = minute;
                    rings.invalidate();
                    onAlarmChanged.accept(minute);
                }
            };
            handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            f.addView(handle, new FrameLayout.LayoutParams(-1, -1));
        }
        GradientDrawable hitArea = new GradientDrawable();
        hitArea.setShape(GradientDrawable.OVAL);
        hitArea.setColor(Color.TRANSPARENT);
        center.setBackground(hitArea);
        center.setContentDescription(alarmMinutes != null ? "Wake-up alarm time"
            : active ? (paused ? "Recording paused. Tap to end session." : "Listening. Tap to end session.")
                     : "Tap to start listening.");
        center.setOnClickListener(v -> {
            if (alarmMinutes == null)
                onTap.run();
        });
        center.setClickable(alarmMinutes == null);
        center.setEnabled(alarmMinutes == null);
        center.setFocusable(alarmMinutes == null);
        f.addView(center, new FrameLayout.LayoutParams(dp(174), dp(174), Gravity.CENTER));
        f.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int size = Math.round(Math.min(right - left, bottom - top) * .57f);
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) center.getLayoutParams();
            if (params.width != size || params.height != size) {
                params.width = size;
                params.height = size;
                center.setLayoutParams(params);
            }
        });
        return f;
    }
}
