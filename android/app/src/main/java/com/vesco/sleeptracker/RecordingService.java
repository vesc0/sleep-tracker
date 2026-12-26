package com.vesco.sleeptracker;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;
import java.io.*;
import java.nio.*;
import java.util.*;

public final class RecordingService extends Service {
    static final String START = "start", STOP = "stop", RETRY = "retry", REFRESH = "refresh";
    private static final String CHANNEL = "recording_live";
    static volatile boolean active;
    static volatile long started;
    static volatile String paused;
    private volatile boolean stopping, retry;
    private Thread capture;
    private static final int NOTICE = 41;
    private Archive archive;
    private PowerManager.WakeLock wake;
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
    static void refresh(Context context) {
        if (!active)
            return;
        try {
            context.startService(new Intent(context, RecordingService.class).setAction(REFRESH));
        } catch (IllegalStateException ignored) {
        }
    }
    @Override
    public void onCreate() {
        super.onCreate();
        archive = Archive.of(this);
        NotificationChannel channel = new NotificationChannel(
            CHANNEL, "Overnight recording", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    private String activeAlarmText() {
        long at = archive.prefs.getLong("wakeAlarmAt", 0);
        if (at <= System.currentTimeMillis())
            return null;
        return android.text.format.DateFormat.getTimeFormat(this).format(new Date(at));
    }
    private Notification notice() {
        PendingIntent open = PendingIntent.getActivity(
            this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(
            this, 1, new Intent(this, RecordingService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        String alarmTime = activeAlarmText();
        boolean isPaused = paused != null;
        String text = isPaused
            ? paused
            : (alarmTime != null ? "In bed · Alarm " + alarmTime : "In bed");
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(isPaused ? "Recording paused" : "Sleep Tracker")
            .setContentText(text)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(0xff4c3d99)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(!isPaused)
            .setWhen(started > 0 ? started : System.currentTimeMillis())
            .setUsesChronometer(!isPaused)
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "End session", stop).build());
        if (Build.VERSION.SDK_INT >= 36) {
            Bundle extras = new Bundle();
            extras.putBoolean("android.requestPromotedOngoing", true);
            builder.addExtras(extras);
            builder.setShortCriticalText(isPaused ? "Paused" : (alarmTime != null ? alarmTime : "In bed"));
        }
        return builder.build();
    }
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        if (REFRESH.equals(action)) {
            if (active)
                status();
            else
                stopSelf();
            return START_NOT_STICKY;
        }
        if (STOP.equals(action)) {
            stopping = true;
            if (!active)
                stopSelf();
            return START_NOT_STICKY;
        }
        if (RETRY.equals(action)) {
            retry = true;
            if (!active)
                stopSelf();
            return START_NOT_STICKY;
        }
        if (!START.equals(action) || active)
            return START_NOT_STICKY;
        try {
            started = System.currentTimeMillis();
            stopping = false;
            paused = null;
            startForeground(NOTICE, notice(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            wake = getSystemService(PowerManager.class)
                       .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SleepTracker:recording");
            wake.acquire();
            active = true;
            capture = new Thread(this::record, "Night microphone");
            capture.start();
            Tracker.changed();
        } catch (Exception e) {
            Tracker.error(e);
            active = false;
            stopSelf();
        }
        return START_NOT_STICKY;
    }
    private AudioRecord microphone(int rate) {
        int min =
            AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord r = new AudioRecord.Builder()
                            .setAudioSource(MediaRecorder.AudioSource.MIC)
                            .setAudioFormat(new AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(rate)
                                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                    .build())
                            .setBufferSizeInBytes(Math.max(rate / 2, min * 2))
                            .build();
        try {
            r.startRecording();
            if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IllegalStateException("Microphone unavailable");
            return r;
        } catch (RuntimeException e) {
            r.release();
            throw e;
        }
    }
    private void pause(Night n, String why, long at) {
        if (paused != null)
            return;
        paused = why;
        archive.gap(n.id, at, why);
        status();
    }
    private void status() {
        getSystemService(NotificationManager.class).notify(NOTICE, notice());
        Tracker.changed();
    }
    private void record() {
        Night night = null;
        AudioRecord mic = null;
        WaveFile fullWave = null;
        AudioCodec.Encoder fullAac = null;
        boolean interrupted = false;
        try {
            // Wait for process-start recovery before creating an unfinished session.
            Tracker.storage.submit(() -> {}).get();
            Night.Quality quality = Night.Quality.preference(archive.prefs);
            int rate = quality.rate;
            mic = microphone(rate);
            night = archive.begin(quality);
            started = night.start;
            if (night.full) {
                if (quality.compressed())
                    fullAac = new AudioCodec.Encoder(archive.audioAac(night.id, "full"), rate,
                        quality.bitrate);
                else
                    fullWave = new WaveFile(archive.audioWav(night.id, "full"), rate);
            }
            short[] segment = new short[rate * 8], buffer = new short[1024];
            int filled = 0;
            long runStart = night.start, frames = 0, nextTry = 0;
            while (!stopping) {
                if (mic == null) {
                    if (!retry && SystemClock.elapsedRealtime() < nextTry) {
                        SystemClock.sleep(100);
                        continue;
                    }
                    retry = false;
                    try {
                        mic = microphone(rate);
                    } catch (RuntimeException unavailable) {
                        nextTry = SystemClock.elapsedRealtime() + 2000;
                        continue;
                    }
                }
                int count;
                boolean silenced;
                try {
                    AudioRecordingConfiguration before = mic.getActiveRecordingConfiguration();
                    count = mic.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
                    AudioRecordingConfiguration after = mic.getActiveRecordingConfiguration();
                    silenced = (before != null && before.isClientSilenced())
                        || (after != null && after.isClientSilenced());
                } catch (RuntimeException unavailable) {
                    count = AudioRecord.ERROR_DEAD_OBJECT;
                    silenced = false;
                }
                if (count < 0 || silenced) {
                    long gapAt = runStart + frames * 1000 / rate;
                    if (filled > 0) {
                        save(night, segment, filled, runStart + (frames - filled) * 1000 / rate,
                            fullWave, fullAac);
                        filled = 0;
                    }
                    pause(night,
                        silenced ? "Android silenced the microphone" : "Microphone input was interrupted",
                        gapAt);
                    if (!night.resume) {
                        interrupted = true;
                        break;
                    }
                    if (count < 0) {
                        try {
                            mic.release();
                        } catch (RuntimeException ignored) {
                        }
                        mic = null;
                        nextTry = SystemClock.elapsedRealtime() + 1000;
                    }
                    continue;
                }
                if (count == 0) {
                    SystemClock.sleep(50);
                    continue;
                }
                if (paused != null) {
                    runStart = System.currentTimeMillis() - count * 1000L / rate;
                    frames = 0;
                    archive.closeGap(night.id, runStart);
                    paused = null;
                    status();
                }
                int offset = 0;
                while (offset < count) {
                    int take = Math.min(segment.length - filled, count - offset);
                    System.arraycopy(buffer, offset, segment, filled, take);
                    filled += take;
                    offset += take;
                    frames += take;
                    if (filled == segment.length) {
                        save(night, segment, filled, runStart + (frames - filled) * 1000 / rate,
                            fullWave, fullAac);
                        filled = 0;
                    }
                }
            }
            if (filled > 0)
                save(night, segment, filled, runStart + (frames - filled) * 1000 / rate,
                    fullWave, fullAac);
        } catch (Exception e) {
            interrupted = true;
            Tracker.error(e);
        } finally {
            if (mic != null)
                mic.release();
            if (fullWave != null)
                try {
                    fullWave.close();
                } catch (IOException e) {
                    Tracker.error(e);
                }
            if (fullAac != null)
                try {
                    fullAac.close();
                } catch (IOException | RuntimeException e) {
                    Tracker.error(e);
                }
            if (night != null) {
                try {
                    archive.finish(night.id, System.currentTimeMillis(), interrupted);
                    Tracker.endedId = night.id;
                    Tracker.storage.execute(() -> {
                        try {
                            Tracker.retention(archive);
                        } catch (Exception e) {
                            Tracker.error(e);
                        }
                        Tracker.changed();
                    });
                } catch (Exception e) {
                    Tracker.error(e);
                }
            }
            Tracker.main.post(() -> {
                active = false;
                started = 0;
                paused = null;
                if (wake != null && wake.isHeld())
                    wake.release();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                Tracker.changed();
            });
        }
    }
    private void save(Night n, short[] samples, int count, long start, WaveFile fullWave,
                      AudioCodec.Encoder fullAac) throws IOException {
        Night.Segment s = new Night.Segment();
        s.id = UUID.randomUUID().toString();
        s.start = start;
        s.length = Math.max(1, Math.round(count * 1000.0 / n.rate));
        s.pending = n.enabled != 0 && s.length >= 1500;
        double sum = 0, peak = 0;
        for (int i = 0; i < count; i++) {
            double v = samples[i] / 32768.0;
            sum += v * v;
            peak = Math.max(peak, Math.abs(v));
        }
        s.power = sum / count;
        s.peak = peak;
        if (s.pending || fullWave != null || fullAac != null) {
            byte[] pcm = new byte[count * 2];
            ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples, 0, count);
            if (s.pending) {
                boolean written = false;
                if (n.quality.compressed()) {
                    try {
                        AudioCodec.encodePcm(pcm, n.rate, n.quality.bitrate, archive.audioAac(n.id, s.id));
                        written = true;
                    } catch (IOException ignored) {
                        // Fall back to WAV for this segment so a transient codec error never ends the session.
                    }
                }
                if (!written)
                    try (WaveFile wav = new WaveFile(archive.audioWav(n.id, s.id), n.rate)) {
                        wav.append(pcm);
                    }
            }
            if (fullWave != null)
                fullWave.append(pcm);
            if (fullAac != null)
                fullAac.append(pcm, 0, pcm.length);
        }
        archive.segment(n, s);
    }
    @Override
    public void onDestroy() {
        stopping = true;
        if (capture == null && wake != null && wake.isHeld())
            wake.release();
        super.onDestroy();
    }
}
