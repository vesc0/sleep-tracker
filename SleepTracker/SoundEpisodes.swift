// Classification windows locate detected audio within each saved clip.
import Foundation

struct SoundWindow: Codable {
    let sound: NightSound
    let start: Double
    let end: Double
}

struct RecordingLevel: Codable {
    let start: Date
    let duration: Double
    let power: Double
    let peak: Double

    // Floor digital silence so labels and chart coordinates stay finite.
    static func decibels(_ power: Double) -> Double { 10 * log10(max(1e-12, power)) }

    static func average(_ levels: [Self]) -> Double {
        let duration = levels.reduce(0) { $0 + $1.duration }
        return decibels(levels.reduce(0) { $0 + $1.power * $1.duration } / max(duration, 1e-12))
    }

    // Full audio concatenates the measured segments, leaving out recording gaps.
    static func waveform(_ levels: [Self], bars: Int) -> [Float]? {
        let duration = levels.reduce(0) { $0 + $1.duration }
        guard duration > 0, bars > 0 else { return nil }
        var peaks = Array(repeating: Float.zero, count: bars)
        var offset = 0.0
        for level in levels where level.duration > 0 {
            let first = min(bars - 1, Int(offset / duration * Double(bars)))
            offset += level.duration
            let end = min(bars, Int(ceil(offset / duration * Double(bars))))
            for index in first..<max(first + 1, end) {
                peaks[index] = max(peaks[index], Float(level.peak))
            }
        }
        let maximum = max(0.001, peaks.max() ?? 0)
        return peaks.map { $0 / maximum }
    }

    static func percentile(_ sorted: [Double], _ fraction: Double) -> Double {
        decibels(sorted[Int(Double(sorted.count - 1) * fraction)])
    }
}

struct EpisodeReview: Codable, Identifiable {
    let sound: NightSound
    let start: Date
    let end: Date
    var labels: [NightSound]
    var isDismissed: Bool

    var id: String { SoundEpisode.id(sound: sound, start: start) }
}

struct SoundEpisode: Identifiable {
    let sound: NightSound
    let start: Date
    var end: Date
    var clips: [SoundClip]
    var detectedDuration: Double
    var review: EpisodeReview?
    var labels: [NightSound] { review?.labels ?? [sound] }
    var title: String { labels.map(\.title).joined(separator: " · ") }
    var id: String { Self.id(sound: sound, start: start) }

    static func id(sound: NightSound, start: Date) -> String {
        "\(sound.rawValue)-\(start.timeIntervalSinceReferenceDate)"
    }
    var duration: Double { end.timeIntervalSince(start) }
}

extension Night {
    var episodes: [SoundEpisode] {
        let clips = activeClips.sorted { $0.startedAt < $1.startedAt }
        var episodes: [SoundEpisode] = []
        for sound in NightSound.allCases {
            // Initial gap allowances accommodate breaths, pauses in speech, and cough clusters.
            let gap: Double = switch sound { case .snoring: 12; case .speech: 4; case .cough: 3 }
            let reviews = (episodeReviews ?? []).filter { $0.sound == sound }.sorted { $0.start < $1.start }
            var reviewIndex = 0
            var current: SoundEpisode?
            for clip in clips where clip.labels.contains(sound) {
                var windows = clip.windows?.filter { $0.sound == sound } ?? []
                // Legacy and manually added labels have clip-level timing only.
                if windows.isEmpty { windows = [.init(sound: sound, start: 0, end: clip.duration)] }
                for window in windows.sorted(by: { $0.start < $1.start }) {
                    let start = clip.startedAt.addingTimeInterval(max(0, window.start))
                    let end = clip.startedAt.addingTimeInterval(min(clip.duration, window.end))
                    guard end > start else { continue }
                    // Keep reviewed boundaries intact if more clips are analyzed later.
                    while reviewIndex < reviews.count, reviews[reviewIndex].end <= start { reviewIndex += 1 }
                    let review = reviewIndex < reviews.count && reviews[reviewIndex].start <= start
                        ? reviews[reviewIndex] : nil
                    if let previousEnd = current?.end, current?.review?.id == review?.id,
                       start.timeIntervalSince(previousEnd) <= gap,
                       !(gaps ?? []).contains(where: { $0.start >= previousEnd && $0.start < start }) {
                        // Count overlapping evidence once and exclude pauses from sound totals.
                        current?.detectedDuration += max(0, end.timeIntervalSince(max(previousEnd, start)))
                        current?.end = max(previousEnd, end)
                        if current?.clips.last?.id != clip.id { current?.clips.append(clip) }
                    } else {
                        if let current { episodes.append(current) }
                        current = SoundEpisode(sound: sound, start: start, end: end, clips: [clip],
                                               detectedDuration: end.timeIntervalSince(start), review: review)
                    }
                }
            }
            if let current { episodes.append(current) }
        }
        return episodes.filter { $0.review?.isDismissed != true }.sorted { $0.start < $1.start }
    }

    mutating func saveReview(_ review: EpisodeReview) {
        var reviews = episodeReviews ?? []
        reviews.removeAll { $0.id == review.id }
        if review.isDismissed || review.labels != [review.sound] { reviews.append(review) }
        episodeReviews = reviews.isEmpty ? nil : reviews
    }
}
