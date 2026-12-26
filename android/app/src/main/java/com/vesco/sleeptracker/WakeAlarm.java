package com.vesco.sleeptracker;

import android.app.*;
import android.content.*;
import android.os.Build;
import java.time.*;

public final class WakeAlarm extends BroadcastReceiver {
    static final String FIRE = "com.vesco.sleeptracker.WAKE_ALARM";
    private static final int REQUEST = 43;
    static long nextTime(int minutes) {
        return nextTime(LocalDateTime.now(), minutes);
    }
    static long nextTime(LocalDateTime now, int minutes) {
        LocalDateTime next = now.toLocalDate().atTime(minutes / 60, minutes % 60);
        if (!next.isAfter(now))
            next = next.plusDays(1);
        return next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
    static void schedule(Context context, int minutes) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms())
            throw new SecurityException("Allow exact alarms for Sleep Tracker to schedule a wake-up alarm.");
        long at = nextTime(minutes);
        Intent fire = new Intent(context, WakeAlarm.class).setAction(FIRE);
        PendingIntent operation = PendingIntent.getBroadcast(
            context, REQUEST, fire, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent show = PendingIntent.getActivity(
            context, REQUEST, new Intent(context, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), operation);
        Archive.of(context).prefs.edit().putLong("wakeAlarmAt", at).apply();
        RecordingService.refresh(context);
    }
    static void scheduleStored(Context context) {
        SharedPreferences prefs = Archive.of(context).prefs;
        long at = prefs.getLong("wakeAlarmAt", 0);
        if (at <= System.currentTimeMillis()) {
            prefs.edit().remove("wakeAlarmAt").apply();
            return;
        }
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
            prefs.edit().remove("wakeAlarmAt").apply();
            return;
        }
        Intent fire = new Intent(context, WakeAlarm.class).setAction(FIRE);
        PendingIntent operation = PendingIntent.getBroadcast(
            context, REQUEST, fire, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent show = PendingIntent.getActivity(
            context, REQUEST, new Intent(context, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), operation);
    }
    static void cancel(Context context) {
        PendingIntent operation = PendingIntent.getBroadcast(
            context, REQUEST, new Intent(context, WakeAlarm.class).setAction(FIRE),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        context.getSystemService(AlarmManager.class).cancel(operation);
        Archive.of(context).prefs.edit().remove("wakeAlarmAt").apply();
        RecordingService.refresh(context);
        context.stopService(new Intent(context, WakeAlarmService.class));
        context.getSystemService(NotificationManager.class).cancel(WakeAlarmService.NOTICE);
    }
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!FIRE.equals(intent.getAction()))
            return;
        Archive.of(context).prefs.edit().remove("wakeAlarmAt").apply();
        RecordingService.refresh(context);
        Intent service = new Intent(context, WakeAlarmService.class).setAction(WakeAlarmService.START);
        if (Build.VERSION.SDK_INT >= 26)
            context.startForegroundService(service);
        else
            context.startService(service);
    }
}
