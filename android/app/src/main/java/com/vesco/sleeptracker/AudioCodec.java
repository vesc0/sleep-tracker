package com.vesco.sleeptracker;

import android.media.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;

final class AudioCodec {
    private AudioCodec() {}

    static void encodePcm(byte[] pcm, int rate, int bitrate, File output) throws IOException {
        try (Encoder encoder = new Encoder(output, rate, bitrate)) {
            encoder.append(pcm, 0, pcm.length);
        } catch (IOException | RuntimeException e) {
            output.delete();
            new File(output.getPath() + ".tmp").delete();
            if (e instanceof IOException)
                throw (IOException) e;
            throw new IOException("AAC encoding failed.", e);
        }
    }

    static short[] samples(File path) throws IOException {
        if (path.getName().endsWith(".wav"))
            return WaveFile.samples(path);
        return decode(path);
    }

    static final class Encoder implements Closeable {
        private final File output, temporary;
        private final int rate;
        private final MediaCodec codec;
        private final MediaMuxer muxer;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private int track = -1;
        private long frames;
        private boolean muxerStarted, closed;

        Encoder(File output, int rate, int bitrate) throws IOException {
            this.output = output;
            this.temporary = new File(output.getPath() + ".tmp");
            this.rate = rate;
            if (temporary.exists() && !temporary.delete())
                throw new IOException("Could not replace the temporary audio file.");
            MediaCodec created = null;
            MediaMuxer container = null;
            try {
                MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1);
                format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
                created = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                created.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                container = new MediaMuxer(temporary.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                created.start();
            } catch (IOException | RuntimeException e) {
                if (created != null)
                    created.release();
                if (container != null)
                    container.release();
                temporary.delete();
                if (e instanceof IOException)
                    throw (IOException) e;
                throw new IOException("AAC encoder could not be started.", e);
            }
            codec = created;
            muxer = container;
        }

        synchronized void append(byte[] pcm, int offset, int length) throws IOException {
            if (closed)
                throw new IOException("AAC encoder is already closed.");
            if (length % 2 != 0)
                throw new IOException("PCM audio must contain complete 16-bit samples.");
            int end = offset + length;
            while (offset < end) {
                int input = codec.dequeueInputBuffer(10000);
                if (input < 0) {
                    drain(false);
                    continue;
                }
                ByteBuffer buffer = codec.getInputBuffer(input);
                if (buffer == null)
                    throw new IOException("AAC encoder input buffer is unavailable.");
                buffer.clear();
                int count = Math.min(end - offset, buffer.remaining());
                count -= count % 2;
                if (count == 0)
                    throw new IOException("AAC encoder input buffer is too small.");
                buffer.put(pcm, offset, count);
                long presentationTime = frames * 1_000_000L / rate;
                codec.queueInputBuffer(input, 0, count, presentationTime, 0);
                frames += count / 2;
                offset += count;
                drain(false);
            }
        }

        private boolean drain(boolean ending) throws IOException {
            int waits = 0;
            while (true) {
                int outputIndex = codec.dequeueOutputBuffer(info, ending ? 10000 : 0);
                if (outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (ending && ++waits < 1000)
                        continue;
                    return false;
                }
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (muxerStarted)
                        throw new IOException("AAC encoder changed format after output started.");
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                    continue;
                }
                if (outputIndex < 0)
                    continue;
                ByteBuffer encoded = codec.getOutputBuffer(outputIndex);
                if (encoded == null) {
                    codec.releaseOutputBuffer(outputIndex, false);
                    throw new IOException("AAC encoder output buffer is unavailable.");
                }
                boolean endOfStream = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    if (!muxerStarted)
                        throw new IOException("AAC encoder produced audio before its format.");
                    encoded.position(info.offset);
                    encoded.limit(info.offset + info.size);
                    muxer.writeSampleData(track, encoded, info);
                }
                codec.releaseOutputBuffer(outputIndex, false);
                if (endOfStream)
                    return true;
            }
        }

        @Override
        public synchronized void close() throws IOException {
            if (closed)
                return;
            closed = true;
            boolean complete = false;
            try {
                if (frames == 0) {
                    return;
                }
                int input = -1;
                for (int waits = 0; waits < 500; waits++) {
                    drain(false);
                    input = codec.dequeueInputBuffer(10000);
                    if (input >= 0)
                        break;
                }
                if (input < 0)
                    throw new IOException("AAC encoder did not accept the end of the recording.");
                codec.queueInputBuffer(input, 0, 0, frames * 1_000_000L / rate,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                if (!drain(true) || !muxerStarted)
                    throw new IOException("AAC encoder did not finish the recording.");
                muxer.stop();
                complete = true;
            } catch (RuntimeException e) {
                throw new IOException("AAC encoding could not be finalized.", e);
            } finally {
                try {
                    codec.release();
                } finally {
                    try {
                        muxer.release();
                    } finally {
                        if (!complete)
                            temporary.delete();
                    }
                }
            }
            if (!complete)
                return;
            try {
                Files.move(temporary.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                temporary.delete();
                throw new IOException("Could not save the AAC recording.", e);
            }
        }
    }

    private static short[] decode(File path) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        boolean decoderStarted = false;
        try {
            extractor.setDataSource(path.getAbsolutePath());
            int track = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    format = candidate;
                    break;
                }
            }
            if (track < 0 || format == null)
                throw new IOException("No playable audio track was found.");
            extractor.selectTrack(track);
            decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            decoder.configure(format, null, null, 0);
            decoder.start();
            decoderStarted = true;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            while (!outputDone) {
                if (!inputDone) {
                    int input = decoder.dequeueInputBuffer(10000);
                    if (input >= 0) {
                        ByteBuffer buffer = decoder.getInputBuffer(input);
                        if (buffer == null)
                            throw new IOException("Audio decoder input buffer is unavailable.");
                        buffer.clear();
                        int size = extractor.readSampleData(buffer, 0);
                        if (size < 0) {
                            decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            decoder.queueInputBuffer(input, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int output = decoder.dequeueOutputBuffer(info, 10000);
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat decoded = decoder.getOutputFormat();
                    int channels = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    int encoding = decoded.containsKey(MediaFormat.KEY_PCM_ENCODING)
                        ? decoded.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                    if (channels != 1 || encoding != AudioFormat.ENCODING_PCM_16BIT)
                        throw new IOException("The decoded AAC format is not mono 16-bit PCM.");
                } else if (output >= 0) {
                    ByteBuffer data = decoder.getOutputBuffer(output);
                    if (data == null)
                        throw new IOException("Audio decoder output buffer is unavailable.");
                    if (info.size > 0) {
                        data.position(info.offset);
                        data.limit(info.offset + info.size);
                        byte[] chunk = new byte[info.size];
                        data.get(chunk);
                        pcm.write(chunk);
                    }
                    outputDone = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    decoder.releaseOutputBuffer(output, false);
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof IOException)
                throw (IOException) e;
            throw new IOException("AAC audio could not be decoded.", e);
        } finally {
            if (decoder != null) {
                try {
                    if (decoderStarted)
                        decoder.stop();
                } finally {
                    decoder.release();
                    extractor.release();
                }
            } else {
                extractor.release();
            }
        }
        byte[] bytes = pcm.toByteArray();
        if (bytes.length == 0 || bytes.length % 2 != 0)
            throw new IOException("The AAC recording contains no valid PCM samples.");
        short[] samples = new short[bytes.length / 2];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
        return samples;
    }
}
