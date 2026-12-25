package com.vesco.sleeptracker;

import android.content.*;
import android.content.res.AssetFileDescriptor;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.util.*;
import java.util.concurrent.*;
import org.tensorflow.lite.Interpreter;

final class Analysis {
    static final int HOP_SAMPLES = 11700;
    private static final int ACTIVE_COMMIT_BATCH = 32;
    private static final int QUIET_COMMIT_BATCH = 128;

    static volatile String running;
    static volatile int percent;
    private static volatile boolean cancelled;

    static final class NoiseFloor {
        static final int MIN_SEGMENTS = 20;
        private static final double PERCENTILE = 0.15;
        private static final double POWER_FACTOR = 2.0;
        private static final double PEAK_FACTOR = 1.6;
        private static final double MIN_POWER = 1e-7;
        private static final double MIN_PEAK = 0.0015;

        final double powerThreshold;
        final double peakThreshold;

        private NoiseFloor(double powerThreshold, double peakThreshold) {
            this.powerThreshold = powerThreshold;
            this.peakThreshold = peakThreshold;
        }

        static NoiseFloor of(List<Night.Segment> segments) {
            if (segments == null || segments.size() < MIN_SEGMENTS)
                return null;
            int count = segments.size();
            double[] powers = new double[count];
            double[] peaks = new double[count];
            for (int i = 0; i < count; i++) {
                Night.Segment s = segments.get(i);
                powers[i] = s.power;
                peaks[i] = s.peak;
            }
            Arrays.sort(powers);
            Arrays.sort(peaks);
            int index = (int) ((count - 1) * PERCENTILE);
            return new NoiseFloor(
                Math.max(powers[index] * POWER_FACTOR, MIN_POWER),
                Math.max(peaks[index] * PEAK_FACTOR, MIN_PEAK));
        }

        boolean isQuiet(Night.Segment s) {
            if (s == null || !Double.isFinite(s.power) || !Double.isFinite(s.peak)
                || s.power < 0 || s.peak < 0)
                return false;
            return s.power <= powerThreshold && s.peak <= peakThreshold;
        }
    }

    private static final class DecodedSegment {
        final Night.Segment segment;
        final Future<float[]> pcm;

        DecodedSegment(Night.Segment segment, Future<float[]> pcm) {
            this.segment = segment;
            this.pcm = pcm;
        }
    }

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
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            int inferenceThreads = Math.min(4, Math.max(2, cores));
            int decoderThreads = Math.min(2, Math.max(1, cores / 2));
            ExecutorService decoders = Executors.newFixedThreadPool(decoderThreads);
            Map<Night.Segment, List<Night.Window>> batch = new LinkedHashMap<>();
            try (AssetFileDescriptor asset = app.getAssets().openFd("yamnet.tflite");
                FileInputStream in = asset.createInputStream();
                Interpreter model = new Interpreter(in.getChannel().map(FileChannel.MapMode.READ_ONLY,
                                                        asset.getStartOffset(), asset.getLength()),
                    new Interpreter.Options().setNumThreads(inferenceThreads))) {
                int size = model.getInputTensor(0).numElements();
                int classes = model.getOutputTensor(0).numElements();
                if (size != 15600 || classes != 521)
                    throw new IOException("Unexpected YAMNet model format.");
                NoiseFloor floor = NoiseFloor.of(n.segments);
                List<Night.Segment> active = new ArrayList<>();
                long remaining = n.pendingMs;

                // Skip segments that remain near the night's room-noise floor before decoding audio.
                for (Night.Segment s : n.segments) {
                    if (cancelled)
                        break;
                    if (!s.pending)
                        continue;
                    if (floor != null && floor.isQuiet(s)) {
                        batch.put(s, Collections.emptyList());
                        remaining -= s.length;
                        percent = progress(n, remaining);
                        if (batch.size() >= QUIET_COMMIT_BATCH) {
                            a.classified(n.id, batch);
                            batch.clear();
                        }
                    } else {
                        active.add(s);
                    }
                }
                if (!batch.isEmpty()) {
                    a.classified(n.id, batch);
                    batch.clear();
                }

                if (!cancelled && !active.isEmpty()) {
                    ByteBuffer input = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder());
                    ByteBuffer output = ByteBuffer.allocateDirect(classes * 4).order(ByteOrder.nativeOrder());
                    int prefetch = decoderThreads * 2;
                    ArrayDeque<DecodedSegment> inflight = new ArrayDeque<>(prefetch);
                    int nextToSubmit = 0;
                    while (nextToSubmit < active.size() && inflight.size() < prefetch && !cancelled) {
                        Night.Segment s = active.get(nextToSubmit++);
                        inflight.addLast(new DecodedSegment(s, decoders.submit(
                            () -> resample(AudioCodec.samples(a.audio(n.id, s.id)), n.rate))));
                    }
                    while (!inflight.isEmpty() && !cancelled) {
                        DecodedSegment current = inflight.removeFirst();
                        if (nextToSubmit < active.size() && !cancelled) {
                            Night.Segment next = active.get(nextToSubmit++);
                            inflight.addLast(new DecodedSegment(next, decoders.submit(
                                () -> resample(AudioCodec.samples(a.audio(n.id, next.id)), n.rate))));
                        }
                        float[] pcm;
                        try {
                            pcm = current.pcm.get();
                        } catch (ExecutionException e) {
                            Throwable cause = e.getCause();
                            if (cause instanceof Exception)
                                throw (Exception) cause;
                            throw new IOException("Audio decoding failed.", cause);
                        }
                        List<Night.Window> windows = new ArrayList<>();
                        for (int offset = 0; offset < pcm.length; offset += HOP_SAMPLES) {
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
                                    Math.min(current.segment.length, (offset + length) * 1000L / 16000)));
                            if (offset + length == pcm.length)
                                break;
                        }
                        if (cancelled)
                            break;
                        batch.put(current.segment, windows);
                        remaining -= current.segment.length;
                        percent = progress(n, remaining);
                        if (batch.size() >= ACTIVE_COMMIT_BATCH) {
                            a.classified(n.id, batch);
                            batch.clear();
                        }
                    }
                    if (!batch.isEmpty()) {
                        a.classified(n.id, batch);
                        batch.clear();
                    }
                }
                Tracker.retention(a);
            } catch (Exception | LinkageError e) {
                if (!batch.isEmpty()) {
                    try {
                        a.classified(n.id, batch);
                    } catch (RuntimeException ignored) {
                    }
                }
                Tracker.error(new IOException("Audio analysis stopped. " + e.getMessage(), e));
            } finally {
                decoders.shutdownNow();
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
        if (samples.length == 0)
            return new float[1];
        if (rate == 16000) {
            float[] out = new float[samples.length];
            for (int i = 0; i < samples.length; i++)
                out[i] = samples[i] * (1f / 32768f);
            return out;
        }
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
