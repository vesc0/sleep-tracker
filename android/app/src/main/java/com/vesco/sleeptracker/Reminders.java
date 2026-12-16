package com.vesco.sleeptracker;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.time.*;

public final class Reminders extends BroadcastReceiver {
    private static final String FIRE = "com.vesco.sleeptracker.BEDTIME";
    static void schedule(Context c) {
        SharedPreferences p = Archive.of(c).prefs;
        AlarmManager manager = c.getSystemService(AlarmManager.class);
        PendingIntent pending = PendingIntent.getBroadcast(
            c, 8, new Intent(c, Reminders.class).setAction(FIRE), PendingIntent.FLAG_IMMUTABLE);
        manager.cancel(pending);
        if (!p.getBoolean("remind", false))
            return;
        int minutes = p.getInt("remindTime", 1350), mask = p.getInt("remindDays", 127);
        ZonedDateTime now = ZonedDateTime.now();
        for (int i = 0; i <= 7; i++) {
            LocalDate day = now.toLocalDate().plusDays(i);
            ZonedDateTime at = day.atTime(minutes / 60, minutes % 60).atZone(now.getZone());
            if ((mask & (1 << (day.getDayOfWeek().getValue() - 1))) != 0 && at.isAfter(now)) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pending);
                return;
            }
        }
    }
    @Override
    public void onReceive(Context c, Intent intent) {
        if ("android.intent.action.BOOT_COMPLETED".equals(intent.getAction())
            || "android.intent.action.TIME_SET".equals(intent.getAction())
            || "android.intent.action.TIMEZONE_CHANGED".equals(intent.getAction())
            || "android.intent.action.MY_PACKAGE_REPLACED".equals(intent.getAction()))
            WakeAlarm.scheduleStored(c);
        if (FIRE.equals(intent.getAction()) && Archive.of(c).prefs.getBoolean("remind", false)
            && (Build.VERSION.SDK_INT < 33
                || c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED)) {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(
                "bedtime", "Bedtime reminders", NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open = PendingIntent.getActivity(
                c, 2, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            nm.notify(42,
                new Notification.Builder(c, "bedtime")
                    .setSmallIcon(R.drawable.ic_moon)
                    .setContentTitle("Bedtime reminder")
                    .setContentText("Ready for bed? Open Sleep tracker to start listening.")
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .build());
        }
        schedule(c);
    }
}
