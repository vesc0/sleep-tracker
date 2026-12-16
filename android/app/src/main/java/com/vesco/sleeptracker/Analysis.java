package com.vesco.sleeptracker;

import android.content.*;
import android.content.res.AssetFileDescriptor;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;
import org.tensorflow.lite.Interpreter;

final class Analysis {
    static volatile String running;
    static volatile int percent;
    private static volatile boolean cancelled;
    static synchronized void start(Context context, String id) {
        if (running != null || RecordingService.active || Tracker.managing)
            return;
        Context app = context.getApplicationContext();
        running = id;
        cancelled = false;
        Night n = Archive.of(app).load(id);
        if (n == null || n.pendingMs == 0) {
            running = null;
            return;
        }
        percent = progress(n, n.pendingMs);
        Tracker.changed();
        Tracker.storage.execute(() -> {
            Archive a = Archive.of(app);
            try (AssetFileDescriptor asset = app.getAssets().openFd("yamnet.tflite");
                FileInputStream in = asset.createInputStream();
                Interpreter model = new Interpreter(in.getChannel().map(FileChannel.MapMode.READ_ONLY,
                                                        asset.getStartOffset(), asset.getLength()),
                    new Interpreter.Options().setNumThreads(2))) {
                int size = model.getInputTensor(0).numElements();
                int classes = model.getOutputTensor(0).numElements();
                if (size != 15600 || classes != 521)
                    throw new IOException("Unexpected YAMNet model format.");
                ByteBuffer input = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder());
                ByteBuffer output = ByteBuffer.allocateDirect(classes * 4).order(ByteOrder.nativeOrder());
                long remaining = n.pendingMs;
                for (Night.Segment s : n.segments) {
                    if (cancelled)
                        break;
                    if (!s.pending)
                        continue;
                    float[] pcm = resample(AudioCodec.samples(a.audio(n.id, s.id)), n.rate);
                    List<Night.Window> windows = new ArrayList<>();
                    for (int offset = 0; offset < pcm.length; offset += 7680) {
                        if (cancelled)
                            break;
                        int length = Math.min(size, pcm.length - offset);
                        input.clear();
                        for (int i = 0; i < size; i++) input.putFloat(i < length ? pcm[offset + i] : 0);
                        input.rewind();
                        output.clear();
                        model.run(input, output);
                        output.rewind();
                        int best = 0;
                        float score = -1;
                        for (int i = 0; i < classes; i++) {
                            float p = output.getFloat();
                            if (p > score) {
                                score = p;
                                best = i;
                            }
                        }
                        Night.Sound sound = mapLabel(best);
                        if (sound != null && score >= 0.55f && (n.enabled & sound.bit) != 0)
                            windows.add(new Night.Window(sound, offset * 1000L / 16000,
                                Math.min(s.length, (offset + length) * 1000L / 16000)));
                        if (offset + length == pcm.length)
                            break;
                    }
                    if (cancelled)
                        break;
                    a.classified(n.id, s, windows);
                    remaining -= s.length;
                    percent = progress(n, remaining);
                }
                Tracker.retention(a);
            } catch (Exception | LinkageError e) {
                Tracker.error(new IOException("Audio analysis stopped. " + e.getMessage(), e));
            } finally {
                running = null;
                Tracker.changed();
            }
        });
    }
    static void pause() {
        cancelled = true;
    }
    private static int progress(Night n, long remaining) {
        return remaining == 0
            ? 100
            : (int) Math.max(0, Math.min(99, 100 - 100.0 * remaining / Math.max(1, n.duration)));
    }
    // YAMNet's standard AudioSet class indices.
    static Night.Sound mapLabel(int index) {
        if (index == 38)
            return Night.Sound.SNORING;
        if (index == 42)
            return Night.Sound.COUGH;
        if (index == 0 || index == 1 || index == 2 || index == 3 || index == 12)
            return Night.Sound.SPEECH;
        return null;
    }
    static float[] resample(short[] samples, int rate) {
        int count = Math.max(1, (int) Math.round(samples.length * 16000.0 / rate));
        float[] out = new float[count];
        double step = rate / 16000.0;
        for (int i = 0; i < count; i++) {
            double lo = i * step, hi = Math.min(samples.length, (i + 1) * step), total = 0;
            for (int j = (int) lo; j < hi; j++) total += samples[j] * (Math.min(j + 1, hi) - Math.max(j, lo));
            out[i] = (float) (total / (32768 * Math.max(hi - lo, 1e-9)));
        }
        return out;
    }
}
