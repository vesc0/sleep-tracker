package com.vesco.sleeptracker;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;
import android.provider.Settings;

public final class WakeAlarmService extends Service {
    static final String START = "com.vesco.sleeptracker.WAKE_ALARM_START";
    static final String STOP = "com.vesco.sleeptracker.WAKE_ALARM_STOP";
    static final int NOTICE = 43;
    private Ringtone ringtone;
    private PowerManager.WakeLock wakeLock;
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (STOP.equals(intent == null ? null : intent.getAction())) {
            stopAlarm();
            return START_NOT_STICKY;
        }
        try {
            startForeground(NOTICE, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            PowerManager power = getSystemService(PowerManager.class);
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SleepTracker:wake-alarm");
            wakeLock.acquire(10 * 60 * 1000L);
            if (ringtone == null) {
                ringtone = RingtoneManager.getRingtone(this, Settings.System.DEFAULT_ALARM_ALERT_URI);
                if (ringtone == null)
                    throw new IllegalStateException("No alarm sound is configured on this device.");
                ringtone.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
                if (Build.VERSION.SDK_INT >= 28)
                    ringtone.setLooping(true);
                ringtone.play();
            }
        } catch (RuntimeException e) {
            Tracker.error(e);
            stopAlarm();
        }
        return START_NOT_STICKY;
    }
    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager.getNotificationChannel("wake-alarm") == null) {
            NotificationChannel channel = new NotificationChannel(
                "wake-alarm", "Wake-up alarm", NotificationManager.IMPORTANCE_HIGH);
            channel.setSound(null, null);
            channel.enableVibration(true);
            manager.createNotificationChannel(channel);
        }
        PendingIntent open = PendingIntent.getActivity(
            this, NOTICE, new Intent(this, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(
            this, NOTICE, new Intent(this, WakeAlarmService.class).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, "wake-alarm")
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle("Wake up")
            .setContentText("Your Sleep Tracker alarm is ringing.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "Stop alarm", stop).build())
            .build();
    }
    private void stopAlarm() {
        if (ringtone != null) {
            ringtone.stop();
            ringtone = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
            wakeLock = null;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override
    public void onDestroy() {
        if (ringtone != null) {
            ringtone.stop();
            ringtone = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
            wakeLock = null;
        }
        super.onDestroy();
    }
}
