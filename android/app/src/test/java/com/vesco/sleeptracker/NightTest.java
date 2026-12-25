package com.vesco.sleeptracker;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.Test;

public class NightTest {
    private Night.Segment segment(Night night, long start, long length, Night.Sound sound) {
        Night.Segment s = new Night.Segment();
        s.start = start;
        s.length = length;
        s.labels = sound.bit;
        night.segments.add(s);
        return s;
    }

    @Test
    public void overlappingWindowsCountOnceAndPausesOnlyExtendTheEpisode() {
        Night n = new Night();
        Night.Segment first = segment(n, 0, 8000, Night.Sound.SNORING);
        first.windows.add(new Night.Window(Night.Sound.SNORING, 0, 2000));
        first.windows.add(new Night.Window(Night.Sound.SNORING, 1000, 3000));
        segment(n, 10000, 1000, Night.Sound.SNORING);
        n.summarize();
        assertEquals(1, n.episodes.size());
        assertEquals(4000, n.episodes.get(0).detected);
        assertEquals(11000, n.episodes.get(0).end);
    }

    @Test
    public void microphoneGapsSplitEpisodesAndReduceRecordedDuration() {
        Night n = new Night();
        n.end = 14000;
        segment(n, 0, 8000, Night.Sound.SNORING);
        segment(n, 10000, 4000, Night.Sound.SNORING);
        Night.Gap gap = new Night.Gap();
        gap.start = 8000;
        gap.end = 10000;
        n.gaps.add(gap);
        n.summarize();
        assertEquals(2, n.episodeCount(-1));
        assertEquals(12000, n.duration);
    }

    @Test
    public void dismissRestoreAndManualLabelsRecomputeCounts() {
        Night n = new Night();
        Night.Segment clip = segment(n, 1000, 8000, Night.Sound.COUGH);
        clip.windows.add(new Night.Window(Night.Sound.COUGH, 0, 500));
        clip.labels |= Night.Sound.SPEECH.bit;
        n.summarize();
        assertEquals(2, n.episodeCount(-1));
        assertEquals(
            8000, n.episodes.stream().filter(e -> e.sound == Night.Sound.SPEECH).findFirst().get().detected);
        clip.dismissed = true;
        n.summarize();
        assertEquals(0, n.episodeCount(-1));
        clip.dismissed = false;
        n.summarize();
        assertEquals(1, n.episodeCount(Night.Sound.COUGH.ordinal()));
    }

    @Test
    public void episodeReviewsPreserveBoundariesAndUpdateFilteredCounts() {
        Night n = new Night();
        Night.Segment first = segment(n, 0, 8000, Night.Sound.SNORING);
        first.windows.add(new Night.Window(Night.Sound.SNORING, 1000, 2000));
        Night.Segment second = segment(n, 10000, 8000, Night.Sound.SNORING);
        second.windows.add(new Night.Window(Night.Sound.SNORING, 0, 1000));
        n.reviews.add(new Night.EpisodeReview(
            Night.Sound.SNORING, 1000, 2000, Night.Sound.COUGH.bit, false));
        n.summarize();
        assertEquals(2, n.episodes.size());
        assertEquals(2, n.episodeCount(-1));
        assertEquals(1, n.episodeCount(Night.Sound.SNORING.ordinal()));
        assertEquals(1, n.episodeCount(Night.Sound.COUGH.ordinal()));
        assertEquals("Coughing", n.episodes.get(0).title());

        n.reviews.set(0, new Night.EpisodeReview(
            Night.Sound.SNORING, 1000, 2000, Night.Sound.COUGH.bit, true));
        n.summarize();
        assertEquals(1, n.episodeCount(-1));
        assertEquals(0, n.episodeCount(Night.Sound.COUGH.ordinal()));
        assertEquals(1, n.episodeCount(Night.Sound.SNORING.ordinal()));
    }

    @Test
    public void summaryCountsSurviveDiscardingEpisodeDetails() {
        Night n = new Night();
        segment(n, 0, 8000, Night.Sound.SNORING);
        segment(n, 20000, 8000, Night.Sound.COUGH);
        n.reviews.add(new Night.EpisodeReview(Night.Sound.SNORING, 0, 8000,
            Night.Sound.SNORING.bit | Night.Sound.SPEECH.bit, false));
        n.summarize();
        int total = n.episodeCount(-1);
        int snoring = n.episodeCount(Night.Sound.SNORING.ordinal());
        int speech = n.episodeCount(Night.Sound.SPEECH.ordinal());
        int coughing = n.episodeCount(Night.Sound.COUGH.ordinal());

        n.episodes.clear();

        assertEquals(2, total);
        assertEquals(1, snoring);
        assertEquals(1, speech);
        assertEquals(1, coughing);
        assertEquals(total, n.episodeCount(-1));
        assertEquals(snoring, n.episodeCount(Night.Sound.SNORING.ordinal()));
        assertEquals(speech, n.episodeCount(Night.Sound.SPEECH.ordinal()));
        assertEquals(coughing, n.episodeCount(Night.Sound.COUGH.ordinal()));
    }

    @Test
    public void checkInTagsIncludeAllIosTagsWithoutReorderingExistingStoredBits() {
        assertEquals(10, Night.TAGS.length);
        assertEquals("Late caffeine", Night.TAGS[0]);
        assertEquals("Congestion", Night.TAGS[1]);
        assertEquals("Side sleeping", Night.TAGS[2]);
        assertEquals("Back sleeping", Night.TAGS[3]);
        assertEquals("Stomach sleeping", Night.TAGS[4]);
        assertEquals("Late snack", Night.TAGS[Night.TAG_ORDER[1]]);
    }

    @Test
    public void beforeNoonBelongsToPreviousEvening() {
        LocalDate day = LocalDate.of(2026, 11, 28);
        ZoneId zone = ZoneId.systemDefault();
        assertEquals(
            day.minusDays(1), Night.nightDate(day.atTime(11, 59).atZone(zone).toInstant().toEpochMilli()));
        assertEquals(day, Night.nightDate(day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()));
    }

    @Test
    public void wakeAlarmUsesTheUpcomingTimeOnTheSameDay() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 22, 30);
        long expected = LocalDateTime.of(2026, 12, 15, 23, 0)
                           .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        assertEquals(expected, WakeAlarm.nextTime(now, 23 * 60));
    }

    @Test
    public void wakeAlarmAtOrBeforeNowRollsToTheNextDay() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 23, 0);
        long expected = LocalDateTime.of(2026, 12, 16, 23, 0)
                           .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        assertEquals(expected, WakeAlarm.nextTime(now, 23 * 60));
        assertEquals(LocalDateTime.of(2026, 12, 16, 6, 30)
                         .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            WakeAlarm.nextTime(now, 6 * 60 + 30));
    }

    @Test
    public void levelAverageIsWeightedByRecordedTime() {
        Night n = new Night();
        segment(n, 0, 1000, Night.Sound.COUGH).power = .1;
        segment(n, 1000, 3000, Night.Sound.COUGH).power = .01;
        assertEquals(10 * Math.log10(.0325), Night.averageLevel(n.segments), 1e-8);
        assertEquals(-120.0, Night.db(0), 1e-8);
    }

    @Test
    public void wavHeaderAndPcmSurviveMultipleCheckpoints() throws Exception {
        Path path = Files.createTempFile("sleep-wave-test", ".wav");
        try {
            try (WaveFile wave = new WaveFile(path.toFile(), 44100)) {
                wave.append(new byte[] {1, 0});
                wave.append(new byte[] {-1, -1, 0, -128});
            }
            ByteBuffer header = ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(42, header.getInt(4));
            assertEquals(44100, header.getInt(24));
            assertEquals(6, header.getInt(40));
            assertArrayEquals(new short[] {1, -1, Short.MIN_VALUE}, WaveFile.samples(path.toFile()));
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void waveformCanReadLongFullRecordings() throws Exception {
        Path path = Files.createTempFile("sleep-waveform-test", ".wav");
        try {
            byte[] pcm = new byte[160000 * 2];
            ByteBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            samples.putShort(0, Short.MAX_VALUE);
            samples.putShort(pcm.length - 2, (short) 16384);
            try (WaveFile wave = new WaveFile(path.toFile(), 16000)) {
                wave.append(pcm);
            }
            float[] peaks = WaveFile.peaks(path.toFile(), 112);
            assertEquals(1, peaks[0], 1e-6);
            assertEquals(16384.0 / Short.MAX_VALUE, peaks[111], 1e-6);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    public void hasTrackedNightsMatchesRecordedNightsWithinPeriod() {
        ZoneId zone = ZoneId.systemDefault();
        long now = LocalDateTime.of(2026, 12, 16, 14, 0).atZone(zone).toInstant().toEpochMilli();
        assertFalse(Trends.hasTrackedNights(Collections.emptyList(), 30, now));

        Night zero = new Night();
        zero.start = LocalDateTime.of(2026, 12, 15, 22, 0).atZone(zone).toInstant().toEpochMilli();
        zero.duration = 0;
        assertFalse(Trends.hasTrackedNights(Collections.singletonList(zero), 30, now));

        Night old = new Night();
        old.start = LocalDateTime.of(2026, 11, 15, 22, 0).atZone(zone).toInstant().toEpochMilli();
        old.duration = 3600000;
        assertFalse(Trends.hasTrackedNights(Collections.singletonList(old), 30, now));

        Night within30 = new Night();
        within30.start = LocalDateTime.of(2026, 12, 1, 22, 0).atZone(zone).toInstant().toEpochMilli();
        within30.duration = 3600000;
        assertFalse(Trends.hasTrackedNights(Collections.singletonList(within30), 7, now));
        assertTrue(Trends.hasTrackedNights(Collections.singletonList(within30), 30, now));
    }

    @Test
    public void onlyFullRecordingFilesAreTargetedByAudioCleanup() {
        assertTrue(Archive.isFullRecordingFile("full.wav"));
        assertTrue(Archive.isFullRecordingFile("full.m4a"));
        assertFalse(Archive.isFullRecordingFile("123e4567-e89b-12d3-a456-426614174000.wav"));
        assertFalse(Archive.isFullRecordingFile("123e4567-e89b-12d3-a456-426614174000.m4a"));
    }

    @Test
    public void noiseFloorSkipsQuietBaselineButKeepsShortMumblesAndShortRecordings() {
        List<Night.Segment> shortNight = new ArrayList<>();
        for (int i = 0; i < Analysis.NoiseFloor.MIN_SEGMENTS - 1; i++) {
            Night.Segment s = new Night.Segment();
            s.power = 1e-5;
            s.peak = 0.01;
            shortNight.add(s);
        }
        assertNull(Analysis.NoiseFloor.of(shortNight));

        List<Night.Segment> fullNight = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Night.Segment s = new Night.Segment();
            s.power = 1e-5;
            s.peak = 0.01;
            fullNight.add(s);
        }
        Analysis.NoiseFloor floor = Analysis.NoiseFloor.of(fullNight);
        assertNotNull(floor);

        Night.Segment quiet = new Night.Segment();
        quiet.power = 1.5e-5;
        quiet.peak = 0.012;
        assertTrue(floor.isQuiet(quiet));

        // Brief mumble raises peak noticeably without moving 8s average power much.
        Night.Segment mumble = new Night.Segment();
        mumble.power = 1.2e-5;
        mumble.peak = 0.025;
        assertFalse(floor.isQuiet(mumble));

        Night.Segment loud = new Night.Segment();
        loud.power = 5e-5;
        loud.peak = 0.012;
        assertFalse(floor.isQuiet(loud));
    }

    @Test
    public void compactQualityUses16kHzAndResampleFastPathPreservesSamples() {
        assertEquals(16000, Night.Quality.COMPACT.rate);
        assertEquals(32000, Night.Quality.COMPACT.bitrate);
        float[] pcm = Analysis.resample(new short[] {0, 16384, -32768}, 16000);
        assertEquals(3, pcm.length);
        assertEquals(0f, pcm[0], 1e-6f);
        assertEquals(0.5f, pcm[1], 1e-6f);
        assertEquals(-1f, pcm[2], 1e-6f);
        assertEquals(1, Analysis.resample(new short[0], 16000).length);
    }
}
