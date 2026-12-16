// Episode playback and its waveform share the same sequence of audio ranges.
import Accelerate
import AudioToolbox
import AVFoundation

enum PlaybackID: Equatable {
    case full(UUID)
    case episode(UUID, SoundEpisode.ID)

    var nightID: UUID {
        switch self {
        case let .full(id), let .episode(id, _): id
        }
    }
}

struct AudioExcerpt: Hashable {
    let url: URL
    let offset: TimeInterval
    let duration: TimeInterval

    static func parts(for episode: SoundEpisode, in night: Night, urlFor: (SoundClip) -> URL?) -> [Self] {
        if let full = night.fullRecording, let url = urlFor(full) {
            let offset = night.recordingFraction(at: episode.start) * night.duration
            let end = night.recordingFraction(at: episode.end) * night.duration
            if end > offset { return [Self(url: url, offset: offset, duration: end - offset)] }
        }

        var parts: [Self] = []
        var cursor = episode.start
        for clip in episode.clips {
            let start = max(cursor, clip.startedAt)
            let end = min(episode.end, clip.startedAt.addingTimeInterval(clip.duration))
            guard end > start, let url = urlFor(clip) else { continue }
            parts.append(Self(url: url, offset: start.timeIntervalSince(clip.startedAt),
                              duration: end.timeIntervalSince(start)))
            cursor = end
        }
        return parts
    }

    static func composition(_ parts: [Self]) async throws -> AVComposition {
        let composition = AVMutableComposition()
        guard let track = composition.addMutableTrack(withMediaType: .audio,
                                                      preferredTrackID: kCMPersistentTrackID_Invalid) else {
            throw CocoaError(.fileReadUnknown)
        }
        var cursor = CMTime.zero
        for part in parts {
            try Task.checkCancellation()
            let asset = AVURLAsset(url: part.url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
            guard let source = try await asset.loadTracks(withMediaType: .audio).first else {
                throw CocoaError(.fileReadCorruptFile)
            }
            let available = try await source.load(.timeRange)
            let start = available.start + CMTime(seconds: part.offset, preferredTimescale: 1_000_000)
            let length = min(available.end - start, CMTime(seconds: part.duration, preferredTimescale: 1_000_000))
            guard length > .zero else { continue }
            try track.insertTimeRange(CMTimeRange(start: start, duration: length), of: source, at: cursor)
            cursor = cursor + length
        }
        guard cursor > .zero else { throw CocoaError(.fileReadCorruptFile) }
        return composition
    }
}

enum ClipWaveform {
    static func overview(from url: URL) throws -> [Float] {
        let file = try AVAudioFile(forReading: url)
        let duration = Double(file.length) / file.processingFormat.sampleRate
        return try read([AudioExcerpt(url: url, offset: 0, duration: duration)], bars: 112)
    }

    static func read(_ parts: [AudioExcerpt], bars: Int = 72) throws -> [Float] {
        let duration = parts.reduce(0) { $0 + $1.duration }
        guard duration > 0 else { throw CocoaError(.fileReadCorruptFile) }
        var peaks = Array(repeating: Float.zero, count: bars)
        var elapsed = 0.0
        var readSamples = false
        for part in parts {
            try Task.checkCancellation()
            var ref: ExtAudioFileRef?
            try check(ExtAudioFileOpenURL(part.url as CFURL, &ref))
            guard let file = ref else { throw CocoaError(.fileReadCorruptFile) }
            defer { ExtAudioFileDispose(file) }

            var source = AudioStreamBasicDescription()
            var size = UInt32(MemoryLayout.size(ofValue: source))
            try check(ExtAudioFileGetProperty(file, kExtAudioFileProperty_FileDataFormat, &size, &source))
            let rate = source.mSampleRate
            guard rate > 0, let format = AVAudioFormat(standardFormatWithSampleRate: rate, channels: source.mChannelsPerFrame),
                  let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 4096) else {
                throw CocoaError(.fileReadCorruptFile)
            }
            try check(ExtAudioFileSetProperty(file, kExtAudioFileProperty_ClientDataFormat, size, format.streamDescription))
            let start = Int64((part.offset * rate).rounded())
            let end = start + Int64((part.duration * rate).rounded())
            // ExtAudioFile reports seek failures as errors, including for damaged AAC files.
            if start > 0 { try check(ExtAudioFileSeek(file, start)) }
            var position = start
            while position < end {
                try Task.checkCancellation()
                let time = elapsed + Double(position - start) / rate
                let bin = min(bars - 1, Int(time / duration * Double(bars)))
                let nextTime = Double(bin + 1) * duration / Double(bars)
                let nextFrame = start + Int64(((nextTime - elapsed) * rate).rounded(.up))
                let frames = min(Int64(buffer.frameCapacity), end - position, max(1, nextFrame - position))
                var count = UInt32(frames)
                buffer.frameLength = count
                try check(ExtAudioFileRead(file, &count, buffer.mutableAudioBufferList))
                guard count > 0, let channels = buffer.floatChannelData else { break }
                for channel in 0..<Int(format.channelCount) {
                    var peak: Float = 0
                    vDSP_maxmgv(channels[channel], 1, &peak, vDSP_Length(count))
                    peaks[bin] = max(peaks[bin], peak)
                }
                readSamples = true
                position += Int64(count)
            }
            elapsed += part.duration
        }
        guard readSamples else { throw CocoaError(.fileReadCorruptFile) }
        let maximum = max(0.001, peaks.max() ?? 0)
        return peaks.map { $0 / maximum }
    }

    private static func check(_ status: OSStatus) throws {
        if status != noErr { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
    }
}
