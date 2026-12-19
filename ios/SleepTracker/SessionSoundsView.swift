// Session-level measurements and the recordings behind each episode.
import AVFoundation
import SwiftUI

private extension NightSound {
    var color: Color {
        switch self { case .snoring: accent; case .speech: .mint; case .cough: .orange }
    }
}

private extension SoundEpisode {
    var color: Color { (labels.first ?? sound).color }
}

private func db(_ value: Double) -> String { "\(Int(value.rounded())) dBFS" }

struct SessionSoundsView: View {
    static let graphAnchor = "session-recording-graph"
    let night: Night
    let showGraph: () -> Void
    @State private var selectedID: SoundEpisode.ID?
    @State private var episodeToReveal: SoundEpisode.ID?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @EnvironmentObject private var model: SessionModel

    var body: some View {
        let episodes = night.episodes
        VStack(alignment: .leading, spacing: 14) {
            recordingLevels(episodes, selected: episodes.first { $0.id == selectedID })
            episodeSection(episodes)
        }
        .onChange(of: selectedID) { oldID, _ in
            if let oldID, model.playingID == .episode(night.id, oldID) { model.stopPlayback() }
        }
    }

    private func selectEpisode(_ id: SoundEpisode.ID?) {
        guard id != selectedID else { return }
        episodeToReveal = nil
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.28), completionCriteria: .removed) {
            selectedID = id
        } completion: {
            if selectedID == id { episodeToReveal = id }
        }
    }

    private func episodeSection(_ episodes: [SoundEpisode]) -> some View {
        let dismissedEpisodes = (night.episodeReviews ?? []).filter(\.isDismissed)
        let dismissedClips = night.clips.filter { $0.isDismissed == true }
        let dismissedCount = dismissedEpisodes.count + dismissedClips.count
        return VStack(alignment: .leading, spacing: 14) {
            Text("Sound episodes").font(.headline)
            if night.needsAnalysis {
                Text("Totals so far").font(.caption).foregroundStyle(muted)
            } else if night.options?.sounds.isEmpty == true {
                Text("Sound detection was off for this session.").foregroundStyle(muted)
            } else if episodes.isEmpty && dismissedCount == 0 {
                Text("No nighttime sounds were flagged.").foregroundStyle(muted)
            }
            ForEach(NightSound.allCases, id: \.self) { sound in
                let group = episodes.filter { $0.labels.contains(sound) }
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
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(episodes) { episode in
                    Divider()
                    EpisodeRow(episode: episode, night: night, expanded: Binding(
                        get: { selectedID == episode.id },
                        set: { selectEpisode($0 ? episode.id : nil) }
                    ), showGraph: showGraph)
                    .background {
                        if episodeToReveal == episode.id {
                            ExpandedEpisodeReveal(animated: !reduceMotion) {
                                if episodeToReveal == episode.id { episodeToReveal = nil }
                            }
                        }
                    }
                }
            }
            if dismissedCount > 0 {
                Divider()
                DisclosureGroup("Dismissed detections (\(dismissedCount))") {
                    ForEach(dismissedEpisodes) { review in
                        dismissedRow(review.labels.map(\.title).joined(separator: " · "), time: review.start) {
                            var restored = review
                            restored.isDismissed = false
                            model.saveReview(restored, in: night.id)
                        }
                    }
                    ForEach(dismissedClips) { clip in
                        dismissedRow(clip.soundTitle, time: clip.startedAt) {
                            model.editClip(clip.id, in: night.id) { $0.isDismissed = nil }
                        }
                    }
                }
                .font(.subheadline)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(surface, in: RoundedRectangle(cornerRadius: 16))
    }

    private func dismissedRow(_ title: String, time: Date, restore: @escaping () -> Void) -> some View {
        HStack {
            Text(title)
            Text(time, style: .time).foregroundStyle(muted)
            Spacer()
            Button("Restore", action: restore)
                .disabled(model.analyzingID == night.id)
        }
        .padding(.vertical, 6)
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
                Label("\(selected.title) · \(selected.start.formatted(date: .omitted, time: .standard)) – \(selected.end.formatted(date: .omitted, time: .standard))",
                      systemImage: "scope")
                    .font(.caption.monospacedDigit()).foregroundStyle(selected.color)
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
        VStack {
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

                EpisodeMarkers(episodes: episodes, playingID: model.playingID, nightID: night.id) {
                    $0.timeIntervalSince(night.startedAt) / night.elapsed
                }
            }
            .overlay {
                if let selected {
                    EpisodeHighlight(start: selected.start.timeIntervalSince(night.startedAt) / night.elapsed,
                                     end: selected.end.timeIntervalSince(night.startedAt) / night.elapsed,
                                     color: selected.color)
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
    let playingID: PlaybackID?
    let nightID: UUID
    let fraction: (Date) -> Double

    var body: some View {
        Canvas { context, size in
            for episode in episodes {
                let start = fraction(episode.start) * size.width
                let end = fraction(episode.end) * size.width
                let width = min(size.width, max(3, end - start))
                let playing = playingID == .episode(nightID, episode.id)
                for sound in episode.labels {
                    let lane = NightSound.allCases.firstIndex(of: sound) ?? 0
                    let rect = CGRect(x: min(size.width - width, max(0, start)), y: CGFloat(lane * 8),
                                      width: width, height: 6)
                    context.fill(Path(roundedRect: rect, cornerRadius: 2), with: .color(playing ? .white : sound.color))
                }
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

    private var playbackID: PlaybackID { .full(recording.id) }
    private var isPlaying: Bool { model.playingID == playbackID }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Full recording").font(.subheadline.weight(.semibold))
            TimelineView(.animation(minimumInterval: 0.25, paused: !isPlaying)) { _ in
                let progress = model.playbackFraction(for: playbackID) ?? startFraction
                let time = night.recordingTime(at: progress).formatted(date: .omitted, time: .standard)
                VStack(spacing: 4) {
                    WaveformSlider(peaks: peaks ?? [], progress: progress, positionLabel: time, seek: seek)
                        .overlay {
                            if let selected {
                                EpisodeHighlight(start: night.recordingFraction(at: selected.start),
                                                 end: night.recordingFraction(at: selected.end),
                                                 color: selected.color)
                            }
                        }
                    if !episodes.isEmpty {
                        EpisodeMarkers(episodes: episodes, playingID: model.playingID, nightID: night.id,
                                       fraction: night.recordingFraction(at:))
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
                                startFraction = model.playbackFraction(for: playbackID) ?? progress
                                model.stopPlayback()
                            } else {
                                model.play(playbackID, from: startFraction) { AVPlayerItem(url: url) }
                                startFraction = 0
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
                try? ClipWaveform.overview(from: url)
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
            model.seekPlayback(playbackID, to: position)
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

// Measure the expanded row in the actual scroll view after the selection animation settles.
private struct ExpandedEpisodeReveal: UIViewRepresentable {
    let animated: Bool
    let finished: () -> Void

    func makeUIView(context: Context) -> Marker {
        let view = Marker()
        view.isUserInteractionEnabled = false
        return view
    }

    func updateUIView(_ view: Marker, context: Context) {
        view.animated = animated
        view.finished = finished
        view.setNeedsLayout()
    }

    static func dismantleUIView(_ view: Marker, coordinator: ()) {
        view.finished = nil
    }

    final class Marker: UIView {
        var animated = false
        var finished: (() -> Void)?

        override func layoutSubviews() {
            super.layoutSubviews()
            // The enclosing scroll view sets its content size during this layout pass.
            DispatchQueue.main.async { [weak self] in self?.revealIfNeeded() }
        }

        private func revealIfNeeded() {
            guard let finished, !bounds.isEmpty else { return }
            var ancestor = superview
            while let parent = ancestor {
                if let scroll = parent as? UIScrollView {
                    let row = convert(bounds, to: scroll).insetBy(dx: 0, dy: -8)
                    scroll.scrollRectToVisible(row, animated: animated)
                    self.finished = nil
                    finished()
                    return
                }
                ancestor = parent.superview
            }
        }
    }
}

private struct EpisodeRow: View {
    let episode: SoundEpisode
    let night: Night
    @Binding var expanded: Bool
    let showGraph: () -> Void

    @EnvironmentObject private var model: SessionModel
    @State private var startFraction = 0.0
    @State private var editingLabels = false

    private var playbackID: PlaybackID { .episode(night.id, episode.id) }
    private var isPlaying: Bool { model.playingID == playbackID }

    var body: some View {
        let parts = AudioExcerpt.parts(for: episode, in: night) { model.audioURL(for: $0, in: night) }
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                if parts.isEmpty {
                    Image(systemName: "waveform.slash")
                        .foregroundStyle(muted)
                        .frame(width: 44, height: 44)
                        .accessibilityLabel("Audio unavailable")
                } else {
                    Button {
                        if isPlaying {
                            model.stopPlayback()
                            startFraction = 0
                        } else {
                            expanded = true
                            model.play(playbackID, from: startFraction) {
                                AVPlayerItem(asset: try await AudioExcerpt.composition(parts))
                            }
                            startFraction = 0
                        }
                    } label: {
                        Image(systemName: isPlaying ? "stop.circle.fill" : "play.circle.fill")
                            .font(.title).foregroundStyle(isPlaying ? playbackColor : accent)
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .accessibilityLabel(isPlaying ? "Stop episode" : "Play \(episode.title) episode")
                    .disabled(model.startedAt != nil || model.isBusy || model.managingAudio)
                }

                Button {
                    expanded.toggle()
                } label: {
                    VStack(alignment: .leading, spacing: 3) {
                        coloredTitle.font(.subheadline.weight(.semibold))
                        Text("\(episode.start.formatted(date: .omitted, time: .standard)) · ~\(durationText(episode.duration))")
                            .font(.caption.monospacedDigit()).foregroundStyle(muted)
                    }
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .accessibilityValue(expanded ? "Expanded" : "Collapsed")

                Menu {
                    Button("Edit labels", systemImage: "tag") { editingLabels = true }
                        .disabled(model.analyzingID == night.id)
                    Divider()
                    Button("Dismiss episode", systemImage: "eye.slash") {
                        var review = currentReview
                        review.isDismissed = true
                        if model.saveReview(review, in: night.id) { expanded = false }
                    }
                    .disabled(model.analyzingID == night.id)
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundStyle(accent)
                        .frame(width: 36, height: 44)
                }
                .accessibilityLabel("Episode options")

                Button {
                    expanded.toggle()
                } label: {
                    Image(systemName: expanded ? "chevron.up" : "chevron.down")
                        .font(.footnote.weight(.semibold)).foregroundStyle(accent)
                        .frame(width: 28, height: 44)
                        .contentShape(Rectangle())
                }
                .accessibilityHidden(true)
            }
            if expanded {
                if parts.isEmpty {
                    Text("Audio unavailable").font(.footnote).foregroundStyle(muted)
                } else {
                    EpisodeWaveform(parts: parts, episodeDuration: episode.duration, playbackID: playbackID,
                                    startFraction: $startFraction)
                        .disabled(model.startedAt != nil || model.isBusy || model.managingAudio)
                }
                if let delta = backgroundDifference {
                    Text(delta == 0 ? "Same level as nearby background"
                         : "\(abs(delta)) dB \(delta > 0 ? "above" : "below") nearby background")
                        .font(.footnote).foregroundStyle(muted)
                }
            }
        }
        .padding(.vertical, 6)
        .buttonStyle(.plain)
        .sheet(isPresented: $editingLabels) {
            EpisodeLabelEditor(labels: episode.labels) { labels in
                var review = currentReview
                review.labels = labels
                return model.saveReview(review, in: night.id)
            }
            .presentationDetents([.medium, .large])
        }
    }

    private var coloredTitle: Text {
        let labels = NightSound.allCases.filter { episode.labels.contains($0) }
        guard let first = labels.first else {
            return Text(episode.sound.title).foregroundStyle(episode.sound.color)
        }
        return labels.dropFirst().reduce(Text(first.title).foregroundStyle(first.color)) { partial, sound in
            partial + Text(" · ").foregroundStyle(muted) + Text(sound.title).foregroundStyle(sound.color)
        }
    }

    private var currentReview: EpisodeReview {
        episode.review ?? EpisodeReview(sound: episode.sound, start: episode.start, end: episode.end,
                                        labels: episode.labels, isDismissed: false)
    }

    private var backgroundDifference: Int? {
        guard let levels = night.levels else { return nil }
        let starts = Set(episode.clips.map(\.startedAt))
        let source = levels.filter { starts.contains($0.start) }
        guard !source.isEmpty else { return nil }
        let nearby = levels.filter {
            ($0.start < episode.start && $0.start >= episode.start.addingTimeInterval(-60)
             || $0.start >= episode.end && $0.start < episode.end.addingTimeInterval(60))
                && !starts.contains($0.start)
        }.map(\.power).sorted()
        guard !nearby.isEmpty else { return nil }
        return Int((RecordingLevel.average(source) - RecordingLevel.percentile(nearby, 0.1)).rounded())
    }
}

private struct EpisodeWaveform: View {
    let parts: [AudioExcerpt]
    let episodeDuration: Double
    let playbackID: PlaybackID
    @Binding var startFraction: Double
    @EnvironmentObject private var model: SessionModel
    @State private var peaks: [Float]?
    @State private var waveformFailed = false

    var body: some View {
        let duration = parts.reduce(0) { $0 + $1.duration }
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: model.playingID != playbackID)) { _ in
            let progress = model.playbackFraction(for: playbackID) ?? startFraction
            VStack(spacing: 4) {
                WaveformSlider(peaks: peaks ?? [], progress: progress,
                               positionLabel: "\(durationText(progress * duration)) of \(durationText(duration))") { fraction in
                    if model.playingID == playbackID {
                        model.seekPlayback(playbackID, to: fraction)
                    } else {
                        startFraction = fraction
                    }
                }
                HStack {
                    Text(durationText(progress * duration))
                    Spacer()
                    if peaks == nil { Text(waveformFailed ? "Waveform unavailable" : "Loading waveform…") }
                    Spacer()
                    Text(episodeDuration - duration >= 0.5 ? "\(durationText(duration)) available" : durationText(duration))
                }
                .font(.caption.monospacedDigit()).foregroundStyle(muted)
            }
        }
        .task(id: parts) {
            peaks = nil
            waveformFailed = false
            let reader = Task.detached(priority: .utility) { try? ClipWaveform.read(parts) }
            let values = await withTaskCancellationHandler { await reader.value } onCancel: { reader.cancel() }
            guard !Task.isCancelled else { return }
            peaks = values
            waveformFailed = values == nil
        }
    }
}
