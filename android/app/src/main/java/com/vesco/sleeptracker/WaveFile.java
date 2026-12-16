package com.vesco.sleeptracker;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

/** Mono 16-bit PCM WAV. The full recording's header is checkpointed with every segment. */
final class WaveFile implements Closeable {
    private final RandomAccessFile file;
    private final int rate;
    private long bytes;
    WaveFile(File path, int rate) throws IOException {
        this.rate = rate;
        file = new RandomAccessFile(path, "rw");
        file.setLength(0);
        header();
    }
    void append(byte[] data) throws IOException {
        if (bytes + data.length > 0xffffffffL - 36)
            throw new IOException("The full WAV recording reached its size limit.");
        file.seek(44 + bytes);
        file.write(data);
        bytes += data.length;
        header();
    }
    private void header() throws IOException {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt((int) (36 + bytes));
        b.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
            .putInt(16)
            .putShort((short) 1)
            .putShort((short) 1);
        b.putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt((int) bytes);
        file.seek(0);
        file.write(b.array());
    }
    @Override
    public void close() throws IOException {
        file.close();
    }
    static short[] samples(File path) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            long length = f.length() - 44;
            if (length <= 0 || length > 44100 * 2 * 9 || length % 2 != 0)
                throw new IOException("Invalid audio segment.");
            byte[] bytes = new byte[(int) length];
            f.seek(44);
            f.readFully(bytes);
            short[] pcm = new short[bytes.length / 2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm);
            return pcm;
        }
    }
    static float[] peaks(File path, int bins) throws IOException {
        if (bins <= 0)
            throw new IllegalArgumentException("Waveform needs at least one bin.");
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            long bytes = f.length() - 44;
            if (bytes <= 0 || bytes % 2 != 0)
                throw new IOException("Invalid audio segment.");
            long samples = bytes / 2;
            float[] peaks = new float[bins];
            byte[] buffer = new byte[16384];
            long index = 0;
            f.seek(44);
            while (index < samples) {
                int wanted = (int) Math.min(buffer.length, (samples - index) * 2);
                f.readFully(buffer, 0, wanted);
                for (int offset = 0; offset < wanted; offset += 2, index++) {
                    int raw = (buffer[offset] & 0xff) | (buffer[offset + 1] << 8);
                    short sample = (short) raw;
                    int bin = (int) Math.min(bins - 1, index * bins / samples);
                    peaks[bin] = Math.max(peaks[bin], Math.abs(sample / 32768f));
                }
            }
            float maximum = .001f;
            for (float peak : peaks)
                maximum = Math.max(maximum, peak);
            for (int i = 0; i < peaks.length; i++)
                peaks[i] /= maximum;
            return peaks;
        }
    }
}
