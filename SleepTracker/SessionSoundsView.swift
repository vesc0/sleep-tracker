// Session-level measurements and the recordings behind each episode.
import SwiftUI

private extension NightSound {
    var color: Color {
        switch self { case .snoring: accent; case .speech: .mint; case .cough: .orange }
    }
}

private func db(_ value: Double) -> String { "\(Int(value.rounded())) dBFS" }

struct SessionSoundsView: View {
    static let graphAnchor = "session-recording-graph"
    let night: Night
    let showGraph: () -> Void
    @State private var selectedID: SoundEpisode.ID?
    @EnvironmentObject private var model: SessionModel

    var body: some View {
        let episodes = night.episodes
        VStack(alignment: .leading, spacing: 14) {
            recordingLevels(episodes, selected: episodes.first { $0.id == selectedID })
            Text("Sound episodes").font(.headline)
            if night.needsAnalysis {
                Text("Totals so far").font(.caption).foregroundStyle(muted)
            } else if night.options?.sounds.isEmpty == true {
                Text("Sound detection was off for this session.").foregroundStyle(muted)
            } else if episodes.isEmpty {
                Text("No nighttime sounds were flagged.").foregroundStyle(muted)
            }
            ForEach(NightSound.allCases, id: \.self) { sound in
                let group = episodes.filter { $0.sound == sound }
                if !group.isEmpty {
                    let seconds = group.reduce(0) { $0 + $1.detectedDuration }
                    HStack {
                        Circle().fill(sound.color).frame(width: 8, height: 8)
                        Text(sound.title)
                        Spacer()
                        VStack(alignment: .trailing, spacing: 2) {
                            Text("\(group.count) episode\(group.count == 1 ? "" : "s") · ~\(durationText(seconds))")
                            if night.duration > 0 {
                                Text("\(seconds / night.duration, format: .percent.precision(.fractionLength(1))) of recording")
                                    .font(.caption).foregroundStyle(muted)
                            }
                        }
                    }.font(.subheadline)
                }
            }
            LazyVStack(alignment: .leading, spacing: 12) {
                ForEach(episodes) { episode in
                    EpisodeRow(episode: episode, night: night, expanded: Binding(
                        get: { selectedID == episode.id },
                        set: { selectedID = $0 ? episode.id : nil }
                    ), showGraph: showGraph)
                }
            }
        }
    }

    private func recordingLevels(_ episodes: [SoundEpisode], selected: SoundEpisode?) -> some View {
        let levels = night.levels ?? []
        return VStack(alignment: .leading, spacing: 14) {
            Text("Recording levels").font(.headline)
            if levels.isEmpty {
                Text("Level measurements are unavailable for this session.").foregroundStyle(muted)
            } else {
                let sorted = levels.map(\.power).sorted()
                let peak = levels.map(\.peak).max() ?? 0
                Grid(alignment: .leading, horizontalSpacing: 16, verticalSpacing: 6) {
                    GridRow {
                        level("Quiet", RecordingLevel.percentile(sorted, 0.1))
                        level("Typical", RecordingLevel.percentile(sorted, 0.5))
                    }
                    GridRow {
                        level("Average", RecordingLevel.average(levels))
                        level("Peak", RecordingLevel.decibels(peak * peak))
                    }
                }
            }
            if let full = night.fullRecording, let url = model.audioURL(for: full, in: night) {
                Divider()
                FullRecordingPlayer(night: night, recording: full, url: url, episodes: episodes, selected: selected)
                    .id(Self.graphAnchor)
            } else if night.duration > 0 {
                timeline(episodes, levels: levels, selected: selected)
                    .id(Self.graphAnchor)
            }
            if let selected {
                Label("\(selected.sound.title) · \(selected.start.formatted(date: .omitted, time: .standard)) – \(selected.end.formatted(date: .omitted, time: .standard))",
                      systemImage: "scope")
                    .font(.caption.monospacedDigit()).foregroundStyle(selected.sound.color)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(surface, in: RoundedRectangle(cornerRadius: 16))
    }

    private func level(_ title: String, _ value: Double) -> some View {
        LabeledContent(title, value: db(value)).font(.subheadline.monospacedDigit())
    }

    private func timeline(_ episodes: [SoundEpisode], levels: [RecordingLevel], selected: SoundEpisode?) -> some View {
        let playingID = model.playingID
        return VStack {
            VStack(spacing: 4) {
                Canvas { context, size in
                    let scale = size.width / night.elapsed
                    for level in levels {
                        let x = level.start.timeIntervalSince(night.startedAt) * scale
                        let height = min(1, max(0, 1 + RecordingLevel.decibels(level.power) / 90)) * 44
                        context.fill(Path(CGRect(x: x, y: 44 - height, width: max(1, level.duration * scale),
                                                 height: height)), with: .color(muted.opacity(0.7)))
                    }
                }
                .frame(height: 44)

                EpisodeMarkers(episodes: episodes, playingClipID: playingID) {
                    $0.timeIntervalSince(night.startedAt) / night.elapsed
                }
            }
            .overlay {
                if let selected {
                    EpisodeHighlight(start: selected.start.timeIntervalSince(night.startedAt) / night.elapsed,
                                     end: selected.end.timeIntervalSince(night.startedAt) / night.elapsed,
                                     color: selected.sound.color)
                }
            }
            HStack {
                Text(night.startedAt, style: .time)
                Spacer()
                Text(night.endedAt, style: .time)
            }.font(.caption).foregroundStyle(muted)
        }
    }
}

private struct EpisodeMarkers: View {
    let episodes: [SoundEpisode]
    var playingClipID: UUID?
    let fraction: (Date) -> Double

    var body: some View {
        Canvas { context, size in
            for episode in episodes {
                let start = fraction(episode.start) * size.width
                let end = fraction(episode.end) * size.width
                let width = min(size.width, max(3, end - start))
                let lane = NightSound.allCases.firstIndex(of: episode.sound) ?? 0
                let rect = CGRect(x: min(size.width - width, max(0, start)), y: CGFloat(lane * 8),
                                  width: width, height: 6)
                let playing = playingClipID.map { id in episode.clips.contains { $0.id == id } } ?? false
                context.fill(Path(roundedRect: rect, cornerRadius: 2), with: .color(playing ? .white : episode.sound.color))
            }
        }
        .frame(height: CGFloat(NightSound.allCases.count * 8))
        .allowsHitTesting(false)
    }
}

private struct FullRecordingPlayer: View {
    let night: Night
    let recording: SoundClip
    let url: URL
    let episodes: [SoundEpisode]
    let selected: SoundEpisode?
    @EnvironmentObject private var model: SessionModel
    @State private var startFraction = 0.0
    @State private var peaks: [Float]?

    private var isPlaying: Bool { model.playingID == recording.id }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Full recording").font(.subheadline.weight(.semibold))
            TimelineView(.animation(minimumInterval: 0.25, paused: !isPlaying)) { _ in
                let progress = model.playbackFraction(for: recording.id) ?? startFraction
                let time = night.recordingTime(at: progress).formatted(date: .omitted, time: .standard)
                VStack(spacing: 4) {
                    Group {
                        if let peaks {
                            WaveformSlider(peaks: peaks, progress: progress, positionLabel: time, seek: seek)
                        } else {
                            Slider(value: Binding(get: { progress }, set: seek))
                                .accessibilityLabel("Playback position")
                                .accessibilityValue(time)
                        }
                    }
                    .overlay {
                        if let selected {
                            EpisodeHighlight(start: night.recordingFraction(at: selected.start),
                                             end: night.recordingFraction(at: selected.end),
                                             color: selected.sound.color)
                        }
                    }
                    if !episodes.isEmpty {
                        EpisodeMarkers(episodes: episodes, fraction: night.recordingFraction(at:))
                    }
                    HStack {
                        Text(night.recordingTime(at: 0), style: .time)
                        Spacer()
                        Text(night.recordingTime(at: 1), style: .time)
                    }
                    .font(.caption.monospacedDigit()).foregroundStyle(muted)

                    HStack(spacing: 8) {
                        Button {
                            if isPlaying {
                                startFraction = model.playbackFraction(for: recording.id) ?? progress
                                model.stopPlayback()
                            } else {
                                model.play(recording, in: night, from: startFraction)
                                if isPlaying { startFraction = 0 }
                            }
                        } label: {
                            Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                                .frame(minWidth: 44, minHeight: 44)
                        }
                        .accessibilityLabel(isPlaying ? "Pause full recording" : "Play full recording")
                        Button {
                            if isPlaying { model.stopPlayback() }
                            startFraction = 0
                        } label: {
                            Image(systemName: "stop.fill").frame(minWidth: 44, minHeight: 44)
                        }
                        .accessibilityLabel("Stop full recording")
                        .disabled(!isPlaying && startFraction == 0)
                        Spacer()
                        Text(time).font(.subheadline.monospacedDigit())
                    }
                }
            }
            .disabled(model.startedAt != nil || model.isBusy || model.managingAudio)
        }
        .task(id: url) {
            if let overview = RecordingLevel.waveform(night.levels ?? [], bars: 112) {
                peaks = overview
                return
            }
            // Older archives can have audio without saved level measurements.
            let reader = Task.detached(priority: .utility) {
                try? ClipWaveform.read(from: url, overview: true)
            }
            let values = await withTaskCancellationHandler {
                await reader.value
            } onCancel: {
                reader.cancel()
            }
            if !Task.isCancelled { peaks = values }
        }
    }

    private func seek(_ fraction: Double) {
        let position = min(1, max(0, fraction))
        if isPlaying {
            model.seekPlayback(recording.id, to: position)
        } else {
            startFraction = position
        }
    }
}

private struct EpisodeHighlight: View {
    let start: Double
    let end: Double
    let color: Color

    var body: some View {
        GeometryReader { proxy in
            let width = proxy.size.width
            let lower = min(1, max(0, start)) * width
            let upper = min(1, max(0, end)) * width
            // Keep a seconds-long event visible even on an overnight timeline.
            let band = min(width, max(5, upper - lower))
            RoundedRectangle(cornerRadius: 2)
                .fill(color.opacity(0.36))
                .overlay { RoundedRectangle(cornerRadius: 2).strokeBorder(color, lineWidth: 1.5) }
                .frame(width: band)
                .offset(x: max(0, min(width - band, (lower + upper - band) / 2)))
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

private struct EpisodeRow: View {
    let episode: SoundEpisode
    let night: Night
    @Binding var expanded: Bool
    let showGraph: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Button {
                withAnimation { expanded.toggle() }
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(episode.sound.title).font(.headline)
                        Text("\(episode.start.formatted(date: .omitted, time: .standard)) · ~\(durationText(episode.duration))")
                            .font(.caption).foregroundStyle(muted)
                    }
                    Spacer()
                    Image(systemName: expanded ? "chevron.down" : "chevron.right")
                        .font(.footnote.weight(.semibold)).foregroundStyle(accent)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(expanded ? "Expanded" : "Collapsed")
            if expanded {
                VStack(alignment: .leading, spacing: 10) {
                    if night.duration > 0 {
                        Button("Show on recording graph", systemImage: "scope", action: showGraph)
                            .foregroundStyle(episode.sound.color)
                    }
                    if let levels = night.levels {
                        let starts = Set(episode.clips.map(\.startedAt))
                        let source = levels.filter { starts.contains($0.start) }
                        if let peak = source.map(\.peak).max() {
                            let average = RecordingLevel.average(source)
                            Text("Source clips · \(db(average)) average · \(db(RecordingLevel.decibels(peak * peak))) peak")
                            let nearby = levels.filter {
                                ($0.start < episode.start && $0.start >= episode.start.addingTimeInterval(-60)
                                || $0.start >= episode.end && $0.start < episode.end.addingTimeInterval(60))
                                && !starts.contains($0.start)
                            }.map(\.power).sorted()
                            if !nearby.isEmpty {
                                let delta = Int((average - RecordingLevel.percentile(nearby, 0.1)).rounded())
                                Text("\(abs(delta)) dB \(delta >= 0 ? "above" : "below") nearby background")
                            }
                        }
                    }
                    ForEach(episode.clips) { ClipRow(clip: $0, night: night) }
                }.font(.footnote)
            }
        }
        .padding(12)
        .background(surface, in: RoundedRectangle(cornerRadius: 14))
        .overlay {
            if expanded {
                RoundedRectangle(cornerRadius: 14).strokeBorder(episode.sound.color.opacity(0.7))
                    .allowsHitTesting(false)
            }
        }
    }
}
