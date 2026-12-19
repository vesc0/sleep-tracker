// Summarizes saved sessions by night and displays duration and sound trends.

import Charts
import SwiftUI

struct TrendNight: Identifiable {
    let date: Date
    let sessions: [Night]

    var id: Date { date }
    var duration: TimeInterval { sessions.reduce(0) { $0 + $1.duration } }

    private var analyzedSessions: [Night] { sessions.filter { !$0.needsAnalysis && $0.options?.sounds.isEmpty != true } }

    func episodeCount(for sound: NightSound?) -> Int? {
        let analyzed = analyzedSessions.filter { night in
            guard let sound, let options = night.options else { return true }
            return options.sounds.contains(sound) || night.episodes.contains { $0.labels.contains(sound) }
        }
        guard !analyzed.isEmpty else { return nil }
        let episodes = analyzed.flatMap(\.episodes)
        guard let sound else { return episodes.count }
        return episodes.count { $0.labels.contains(sound) }
    }

    var soundRate: Double? {
        let hours = analyzedSessions.reduce(0) { $0 + $1.duration } / 3_600
        guard hours > 0, let count = episodeCount(for: nil) else { return nil }
        return Double(count) / hours
    }

    var restedRating: Double? {
        let ratings = sessions.compactMap { $0.checkIn?.restedRating }
        guard !ratings.isEmpty else { return nil }
        return Double(ratings.reduce(0, +)) / Double(ratings.count)
    }

    var tags: Set<NightTag> {
        Set(sessions.flatMap { $0.checkIn?.tags ?? [] })
    }

    static func recent(
        _ sessions: [Night], days: Int, now: Date, calendar: Calendar
    ) -> [TrendNight] {
        // Group sessions before noon with the previous evening.
        func nightDate(for date: Date) -> Date {
            let day = calendar.startOfDay(for: date)
            guard calendar.component(.hour, from: date) < 12 else { return day }
            return calendar.date(byAdding: .day, value: -1, to: day) ?? day
        }

        let latest = nightDate(for: now)
        let grouped = Dictionary(grouping: sessions.filter { $0.duration > 0 }) {
            nightDate(for: $0.startedAt)
        }
        return ((1 - days)...0).compactMap { offset in
            calendar.date(byAdding: .day, value: offset, to: latest).map { date in
                TrendNight(date: date, sessions: grouped[date] ?? [])
            }
        }
    }
}

private extension Array where Element == Double {
    var mean: Double? { isEmpty ? nil : reduce(0, +) / Double(count) }
}

struct TrendsView: View {
    let sessions: [Night]
    let openSession: (Night) -> Void

    @Environment(\.calendar) private var calendar
    @Environment(\.timeZone) private var timeZone
    @State private var days = 7
    @State private var sound: NightSound?
    private enum SelectedChart { case duration, sounds, rested, timing }
    @State private var selection: (chart: SelectedChart, day: Int)?

    private func toggleSelection(_ chart: SelectedChart, day: Int) {
        if selection?.chart == chart && selection?.day == day {
            selection = nil
        } else {
            selection = (chart, day)
        }
    }
    @State private var comparisonTag = NightTag.lateCaffeine
    private var sleepSchedule = SleepSchedule()

    private var localCalendar: Calendar {
        var local = calendar
        local.timeZone = timeZone
        return local
    }

    var body: some View {
        NavigationStack {
            TimelineView(.everyMinute) { context in
                let month = TrendNight.recent(sessions, days: 30, now: context.date, calendar: localCalendar)
                let nights = Array(month.suffix(days))
                let tracked = nights.filter { !$0.sessions.isEmpty }
                if tracked.isEmpty {
                    emptyState
                        .safeAreaInset(edge: .top) {
                            if month.contains(where: { !$0.sessions.isEmpty }) {
                                rangePicker.padding(24)
                            }
                        }
                } else {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 20) {
                            rangePicker
                            durationCard(nights, tracked: tracked)
                            soundsCard(nights)
                            restedCard(nights)
                            timingCard(nights)
                            comparisonCard(tracked)
                        }
                        .frame(maxWidth: 460, alignment: .leading)
                        .padding(24)
                        .frame(maxWidth: .infinity, alignment: .top)
                    }
                    .onChange(of: nights.first?.date) { _, _ in selection = nil }
                }
            }
            .background(nightBackground.ignoresSafeArea())
            .navigationTitle("Trends")
            .navigationBarTitleDisplayMode(.large)
        }
        .onChange(of: days) { _, _ in selection = nil }
        .toolbarBackground(nightBackground, for: .tabBar)
        .toolbarBackground(.visible, for: .tabBar)
    }

    private var rangePicker: some View {
        Picker("Date range", selection: $days) {
            Text("7 Days").tag(7)
            Text("30 Days").tag(30)
        }
        .pickerStyle(.segmented)
        .frame(maxWidth: 460)
    }

    private var emptyState: some View {
        ScrollView {
            ContentUnavailableView(
                "No tracked nights", systemImage: "chart.bar",
                description: Text("Record a session to see trends here.")
            )
            .containerRelativeFrame(.vertical)
        }
        .scrollBounceBehavior(.always, axes: .vertical)
    }

    private func durationCard(_ nights: [TrendNight], tracked: [TrendNight]) -> some View {
        let average = tracked.reduce(0) { $0 + $1.duration } / Double(tracked.count)

        return trendCard("Sleep duration", help: "Total recorded time per night (excluding mic gaps). Dashed line = average.\n\nGreen: 7h+ · Yellow: 6–7h · Red: under 6h") {
            averageRow("Avg. · \(tracked.count)/\(days) nights") {
                SleepDurationValue(seconds: average).font(.title)
            }

            Chart {
                ForEach(nights.indices, id: \.self) { index in
                    if nights[index].duration > 0 {
                        nightBar(at: index, value: nights[index].duration / 3_600, axis: "Sleep duration in hours")
                            .foregroundStyle(SleepDurationValue.color(for: nights[index].duration)
                                .opacity(selection?.chart != .duration || selection?.day == index ? 1 : 0.45))
                            .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                            .accessibilityValue(durationText(nights[index].duration))
                    }
                }
                RuleMark(y: .value("Average hours", average / 3_600))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                    .foregroundStyle(muted)
                    .accessibilityHidden(true)
            }
            .chartYScale(domain: 0...max(1, (tracked.map(\.duration).max() ?? 0) / 3_600 * 1.1))
            .chartYAxis {
                AxisMarks { value in
                    AxisGridLine()
                    if let hours = value.as(Double.self) {
                        AxisValueLabel { Text("\(hours, format: .number)h") }
                    }
                }
            }
            .modifier(NightChartAxis(nights: nights) { toggleSelection(.duration, day: $0) })
            if let selection, selection.chart == .duration, nights.indices.contains(selection.day) {
                sessionLinks(for: nights[selection.day])
            }
        }
    }

    private func soundsCard(_ nights: [TrendNight]) -> some View {
        let counts = nights.map { $0.episodeCount(for: sound) }
        let analyzed = counts.compactMap { $0 }
        let maximum = max(1, analyzed.max() ?? 0)

        return trendCard("Nighttime sounds", help: "Detected episodes per analyzed night (dismissed episodes excluded). Dashed line = average.\n\nGreen: 0 · Yellow: 1–5 · Red: 6+", headerAction: {
            Menu {
                Picker("Sound type", selection: $sound) {
                    Text("All sounds").tag(nil as NightSound?)
                    ForEach(NightSound.allCases, id: \.self) { sound in
                        Text(sound.title).tag(Optional(sound))
                    }
                }
            } label: {
                Image(systemName: sound == nil ? "line.3.horizontal.decrease.circle" : "line.3.horizontal.decrease.circle.fill")
                    .foregroundStyle(sound == nil ? muted : accent)
                    .frame(minWidth: 44, minHeight: 44, alignment: .trailing)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("Filter sounds")
            .accessibilityValue(sound?.title ?? "All sounds")
        }) {
            if let average = analyzed.map(Double.init).mean {
                let metric = sound.map { "Avg./night · \($0.title)" } ?? "Avg. episodes/night"
                averageRow("\(metric) · \(analyzed.count)/\(days) nights") {
                    Text(average, format: .number.precision(.fractionLength(0...2)))
                        .font(.title.bold()).monospacedDigit()
                        .foregroundStyle(SoundCountValue.color(for: average))
                }
                Chart {
                    ForEach(nights.indices, id: \.self) { index in
                        if let count = counts[index] {
                            let color = SoundCountValue.color(for: Double(count))
                                .opacity(selection?.chart != .sounds || selection?.day == index ? 1 : 0.45)
                            if count > 0 {
                                nightBar(at: index, value: Double(count), axis: "Episodes")
                                    .foregroundStyle(color)
                                    .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                                    .accessibilityValue(String(count))
                            } else {
                                PointMark(x: .value("Night", Double(index)), y: .value("Episodes", 0.0))
                                    .foregroundStyle(color)
                                    .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                                    .accessibilityValue("0 episodes")
                            }
                        }
                    }
                    RuleMark(y: .value("Average episodes per night", average))
                        .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                        .foregroundStyle(muted)
                        .accessibilityHidden(true)
                }
                .chartYScale(domain: 0...Double(maximum) * 1.1)
                .chartYAxis { AxisMarks(values: .stride(by: max(1, ceil(Double(maximum) / 4)))) }
                .modifier(NightChartAxis(nights: nights) { toggleSelection(.sounds, day: $0) })
                if let selection, selection.chart == .sounds, nights.indices.contains(selection.day) {
                    sessionLinks(for: nights[selection.day])
                }
            } else {
                Text("No analyzed nights · \(sound?.title ?? "All sounds")")
                    .font(.subheadline).foregroundStyle(muted)
            }
        }
    }

    private func restedCard(_ nights: [TrendNight]) -> some View {
        let ratings = nights.compactMap(\.restedRating)
        return trendCard("Rested rating", help: "Your morning check-in ratings (1–5). Only rated nights count toward the average.\n\nGreen: 4–5 · Yellow: 3 · Red: 1–2") {
            if ratings.isEmpty {
                Text("Add a sleep rating to chart how rested you feel.")
                    .font(.subheadline).foregroundStyle(muted)
            } else {
                let average = ratings.reduce(0, +) / Double(ratings.count)
                averageRow("Avg. · \(ratings.count) rated \(ratings.count == 1 ? "night" : "nights")") {
                    RestedScore(value: average, showDecimal: true, valueFont: .title, showScale: false)
                }
                Chart {
                    ForEach(nights.indices, id: \.self) { index in
                        if let rating = nights[index].restedRating {
                            LineMark(x: .value("Night", Double(index)), y: .value("Rested rating", rating))
                                .foregroundStyle(accent.opacity(0.6))
                                .accessibilityHidden(true)
                        }
                    }
                    ForEach(nights.indices, id: \.self) { index in
                        if let rating = nights[index].restedRating {
                            PointMark(x: .value("Night", Double(index)), y: .value("Rested rating", rating))
                                .foregroundStyle(RestedScore.color(for: rating)
                                    .opacity(selection?.chart != .rested || selection?.day == index ? 1 : 0.45))
                                .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                        }
                    }
                }
                .chartYScale(domain: 0.5...5.5)
                .chartYAxis { AxisMarks(values: [1, 2, 3, 4, 5]) }
                .modifier(NightChartAxis(nights: nights) { toggleSelection(.rested, day: $0) })
                if let selection, selection.chart == .rested, nights.indices.contains(selection.day) {
                    sessionLinks(for: nights[selection.day])
                }
            }
        }
    }

    private func averageRow<Value: View>(_ description: String, @ViewBuilder value: () -> Value) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            value().fixedSize(horizontal: true, vertical: false)
            Text(description).foregroundStyle(muted)
                .lineLimit(1).minimumScaleFactor(0.8)
        }
        .font(.subheadline)
        .accessibilityElement(children: .combine)
    }

    private func timingCard(_ nights: [TrendNight]) -> some View {
        let sessions = nights.flatMap(\.sessions)
        let starts = sessions.map { timingHour($0.startedAt, relativeTo: $0.startedAt) }
        let ends = sessions.map { timingHour($0.endedAt, relativeTo: $0.startedAt) }
        let goal = Double(sleepSchedule.bedtimeMinutes) / 60 + (sleepSchedule.bedtimeMinutes < 12 * 60 ? 24 : 0)
        let wakeOffset = (sleepSchedule.wakeMinutes - sleepSchedule.bedtimeMinutes + 1440) % 1440
        let wakeGoalHour = goal + Double(wakeOffset == 0 ? 1440 : wakeOffset) / 60
        let bounds = starts + ends + (sleepSchedule.enabled ? [goal, wakeGoalHour] : [])
        let lower = floor((bounds.min() ?? 20) / 2) * 2 - 0.5
        let upper = ceil((bounds.max() ?? 32) / 2) * 2 + 0.5

        let bedtimes = nights.compactMap { $0.sessions.map(\.startedAt).min() }
        let wakeTimes = nights.compactMap { night -> Double? in
            guard let first = night.sessions.map(\.startedAt).min(),
                  let last = night.sessions.map(\.endedAt).max() else { return nil }
            return timingHour(last, relativeTo: first)
        }

        let averageBedtime = bedtimes.map { timingHour($0, relativeTo: $0) }.mean.map { ($0 * 60).rounded() / 60 }
        let averageWakeUp = wakeTimes.mean.map { ($0 * 60).rounded() / 60 }
        let guideMinute: Int? = if !sleepSchedule.enabled, let averageBedtime, let averageWakeUp {
            Int(((averageBedtime + averageWakeUp) / 2).rounded()) * 60
        } else { nil }
        let goalStroke = StrokeStyle(lineWidth: 1)
        let averageStroke = StrokeStyle(lineWidth: 1.5, dash: [4, 4])

        let bedtimeMinutes = [averageBedtime, sleepSchedule.enabled ? goal : nil]
            .compactMap { $0 }.map { Int(($0 * 60).rounded()) }
        let wakeMinutes = [averageWakeUp, sleepSchedule.enabled ? wakeGoalHour : nil]
            .compactMap { $0 }.map { Int(($0 * 60).rounded()) }
        let axisMinutes = Set(bedtimeMinutes + wakeMinutes + [guideMinute].compactMap { $0 })
        let timeLabels = axisMinutes.sorted(by: >).compactMap { minute -> TimingAxisLabel? in
            guard let time = localCalendar.clockTime(minutes: minute % 1440) else { return nil }
            let isBedtime = bedtimeMinutes.contains(minute)
            let isWakeUp = wakeMinutes.contains(minute)
            let isGuide = !isBedtime && !isWakeUp
            let color = isBedtime == isWakeUp ? muted : (isBedtime ? accent : Color.mint)
            return TimingAxisLabel(minute: minute, time: time, color: color, isGuide: isGuide)
        }

        return trendCard("Bedtime consistency", help: "Circles mark when recording started and diamonds mark when it ended. Dashed lines = averages; solid lines = your goals (when enabled in Settings).") {
            if sessions.isEmpty {
                Text("Record a session to see start and end times.")
                    .font(.subheadline).foregroundStyle(muted)
            } else {
                let bedtime = timingAverage("Bedtime", symbol: "circle.fill", color: accent,
                                            hours: averageBedtime)
                let wakeUp = timingAverage("Wake-up", symbol: "diamond.fill", color: .mint, hours: averageWakeUp)
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 12) {
                        Text("Avg.").foregroundStyle(muted)
                        bedtime
                        wakeUp
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Avg.").foregroundStyle(muted)
                        bedtime
                        wakeUp
                    }
                }
                .font(.subheadline)
                Chart {
                    if sleepSchedule.enabled {
                        RuleMark(y: .value("Bedtime goal", goal))
                            .lineStyle(goalStroke)
                            .foregroundStyle(accent.opacity(0.55))
                        RuleMark(y: .value("Wake-up goal", wakeGoalHour))
                            .lineStyle(goalStroke)
                            .foregroundStyle(Color.mint.opacity(0.55))
                    }
                    if let averageBedtime {
                        RuleMark(y: .value("Average bedtime", averageBedtime))
                            .lineStyle(averageStroke)
                            .foregroundStyle(accent)
                    }
                    if let averageWakeUp {
                        RuleMark(y: .value("Average wake-up", averageWakeUp))
                            .lineStyle(averageStroke)
                            .foregroundStyle(Color.mint)
                    }
                    ForEach(nights.indices, id: \.self) { index in
                        let opacity = selection?.chart != .timing || selection?.day == index ? 1.0 : 0.45
                        ForEach(nights[index].sessions) { session in
                            PointMark(x: .value("Night", Double(index)),
                                      y: .value("Bedtime", timingHour(session.startedAt, relativeTo: session.startedAt)))
                                .foregroundStyle(accent.opacity(opacity))
                                .accessibilityValue(session.startedAt.formatted(date: .omitted, time: .shortened))
                            PointMark(x: .value("Night", Double(index)),
                                      y: .value("Wake-up", timingHour(session.endedAt, relativeTo: session.startedAt)))
                                .symbol(.diamond)
                                .foregroundStyle(Color.mint.opacity(opacity))
                                .accessibilityValue(session.endedAt.formatted(date: .omitted, time: .shortened))
                        }
                    }
                }
                .chartYScale(domain: lower...upper)
                .modifier(TimingAxis(labels: timeLabels))
                .modifier(NightChartAxis(nights: nights) { toggleSelection(.timing, day: $0) })
                if let selection, selection.chart == .timing, nights.indices.contains(selection.day) {
                    sessionLinks(for: nights[selection.day])
                }
            }
        }
    }

    private func timingAverage(_ label: String, symbol: String, color: Color, hours: Double?) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Label(label, systemImage: symbol).foregroundStyle(color)
            if let hours, let time = localCalendar.clockTime(minutes: Int((hours * 60).rounded()) % 1440) {
                Text(time, style: .time).fontWeight(.semibold).monospacedDigit()
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func timingHour(_ time: Date, relativeTo start: Date) -> Double {
        let calendar = localCalendar
        let dayOffset = calendar.dateComponents([.day], from: calendar.startOfDay(for: start),
                                                to: calendar.startOfDay(for: time)).day ?? 0
        let parts = calendar.dateComponents([.hour, .minute], from: time)
        let shift = calendar.component(.hour, from: start) < 12 ? 24 : 0
        return Double(dayOffset * 24 + shift + (parts.hour ?? 0)) + Double(parts.minute ?? 0) / 60
    }

    private func comparisonCard(_ nights: [TrendNight]) -> some View {
        let checkedIn = nights.filter { $0.sessions.contains { $0.checkIn != nil } }
        let tagged = checkedIn.filter { $0.tags.contains(comparisonTag) }
        let other = checkedIn.filter { !$0.tags.contains(comparisonTag) }

        return trendCard("Compare tags", help: "Compares average duration, sound episodes, and sleep rating on checked-in nights with vs. without the selected tag. Percentages show the difference.") {
            Picker("Tag", selection: $comparisonTag) {
                ForEach(NightTag.allCases) { tag in Text(tag.rawValue).tag(tag) }
            }
            .pickerStyle(.menu)
            .frame(maxWidth: .infinity, alignment: .center)

            Grid(alignment: .center, horizontalSpacing: 10, verticalSpacing: 10) {
                GridRow(alignment: .bottom) {
                    Text("Avg.").foregroundStyle(muted)
                        .gridColumnAlignment(.leading)
                    comparisonHeading("With tag", count: tagged.count)
                    comparisonHeading("Without tag", count: other.count)
                }
                Divider()
                comparisonRow("Sleep duration", tagged: tagged.map(\.duration), other: other.map(\.duration)) {
                    SleepDurationValue(seconds: $0)
                }
                Divider()
                comparisonRow("Episodes",
                              tagged: tagged.compactMap { $0.episodeCount(for: nil).map(Double.init) },
                              other: other.compactMap { $0.episodeCount(for: nil).map(Double.init) },
                              countLabel: "analyzed") { count in
                    Text(count, format: .number.precision(.fractionLength(0...1)))
                        .bold().monospacedDigit().foregroundStyle(SoundCountValue.color(for: count))
                }
                Divider()
                comparisonRow("Sleep rating", tagged: tagged.compactMap(\.restedRating),
                              other: other.compactMap(\.restedRating), countLabel: "rated") {
                    RestedScore(value: $0, showDecimal: true, showScale: false)
                }
            }
            .font(.subheadline)
        }
    }

    private func comparisonHeading(_ title: String, count: Int) -> some View {
        VStack(spacing: 3) {
            Text(title).fontWeight(.semibold)
            Text(count == 1 ? "1 night" : "\(count) nights").font(.caption).foregroundStyle(muted)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
    }

    private func comparisonRow<Value: View>(_ title: String, tagged: [Double], other: [Double],
                                            countLabel: String? = nil, @ViewBuilder value: (Double) -> Value) -> some View {
        let baseline = other.mean
        return GridRow(alignment: .top) {
            Text(title)
            VStack(spacing: 3) {
                comparisonValue(tagged, countLabel: countLabel, value: value)
                if let average = tagged.mean, let baseline, baseline > 0 {
                    let change = (average - baseline) / baseline
                    Text(change, format: .percent.precision(.fractionLength(0...1)).sign(strategy: .always(includingZero: false)))
                        .font(.caption.weight(.semibold)).foregroundStyle(muted)
                }
            }
            comparisonValue(other, countLabel: countLabel, value: value)
        }
        .accessibilityElement(children: .combine)
    }

    private func comparisonValue<Value: View>(_ values: [Double], countLabel: String?,
                                              @ViewBuilder value: (Double) -> Value) -> some View {
        VStack(spacing: 3) {
            if let average = values.mean {
                value(average)
                if let countLabel {
                    Text("\(values.count) \(countLabel)").font(.caption).foregroundStyle(muted)
                }
            } else {
                Text("—").foregroundStyle(muted).accessibilityLabel("No data")
            }
        }
    }

    private func trendCard<HeaderAction: View, Content: View>(
        _ title: String, help: String, @ViewBuilder headerAction: () -> HeaderAction = { EmptyView() },
        @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(title).font(.headline).accessibilityAddTraits(.isHeader)
                Spacer()
                HStack(spacing: 0) {
                    headerAction()
                    TrendInfoButton(title: title, help: help)
                }
            }
            content()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(surface, in: RoundedRectangle(cornerRadius: 18))
    }

    private func soundRateColor(_ rate: Double) -> Color {
        // Normalize the five-episode cutoff to an eight-hour session.
        switch rate {
        case 0: .green
        case ...0.625: .yellow
        default: .red
        }
    }

    private func nightBar(at index: Int, value: Double, axis: String) -> RectangleMark {
        // Set both edges in day units so gaps do not affect the width of a bar.
        let center = Double(index)
        return RectangleMark(
            xStart: .value("Night", center - 0.31),
            xEnd: .value("Night", center + 0.31),
            yStart: .value(axis, 0.0),
            yEnd: .value(axis, value)
        )
    }

    private func sessionLinks(for night: TrendNight) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(night.date.formatted(date: .complete, time: .omitted)).font(.headline)
                Spacer()
                Button { selection = nil } label: {
                    Image(systemName: "xmark.circle.fill").frame(width: 44, height: 44)
                }
                .accessibilityLabel("Close selected night")
            }
            if night.sessions.isEmpty {
                Text("No sessions recorded").foregroundStyle(muted)
            }
            ForEach(night.sessions) { session in
                Button {
                    openSession(session)
                } label: {
                    NightRow(night: session, title: session.startedAt.formatted(date: .omitted, time: .shortened))
                }
                .buttonStyle(.plain)
            }
        }
    }
}

struct SleepDurationValue: View {
    let seconds: TimeInterval

    var body: some View {
        Text(durationText(seconds))
            .bold()
            .monospacedDigit()
            .foregroundStyle(Self.color(for: seconds))
    }

    static func color(for seconds: TimeInterval) -> Color {
        switch seconds / 3_600 {
        case ..<6: return .red
        case ..<7: return .yellow
        default: return .green
        }
    }
}

struct RestedScore: View {
    let value: Double
    var showDecimal = false
    var valueFont: Font?
    var showScale = true
    @Environment(\.font) private var inheritedFont

    var body: some View {
        let score = value.formatted(.number.precision(.fractionLength(showDecimal ? 1 : 0)))
        HStack(alignment: .firstTextBaseline, spacing: 0) {
            Text(score).font(valueFont ?? inheritedFont).bold().monospacedDigit().foregroundStyle(Self.color(for: value))
            if showScale {
                Text("/5").fontWeight(.regular).foregroundStyle(.primary)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(score) out of 5")
    }

    static func color(for value: Double) -> Color {
        switch value.rounded() {
        case ...2: return .red
        case 3: return .yellow
        default: return .green
        }
    }
}

private struct TrendInfoButton: View {
    let title: String
    let help: String
    @State private var showingHelp = false

    var body: some View {
        Button {
            showingHelp = true
        } label: {
            Image(systemName: "info.circle")
                .font(.subheadline)
                .foregroundStyle(muted)
                .frame(minWidth: 44, minHeight: 44, alignment: .trailing)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("About \(title)")
        .alert(title, isPresented: $showingHelp) {
            Button("Done", role: .cancel) {}
        } message: {
            Text(help)
        }
    }
}

private struct TimingAxisLabel: Identifiable {
    let minute: Int
    let time: Date
    let color: Color
    let isGuide: Bool

    var id: Int { minute }
    var hour: Double { Double(minute) / 60 }
}

private struct TimingAxis: ViewModifier {
    let labels: [TimingAxisLabel]
    @ScaledMetric(relativeTo: .caption2) private var rowHeight: CGFloat = 16

    func body(content: Content) -> some View {
        content
            .chartYAxis {
                // Reserve the width of the localized times on the trailing axis.
                AxisMarks(position: .trailing, values: labels.map(\.hour)) { tick in
                    if let hour = tick.as(Double.self), let label = labels.first(where: { $0.hour == hour }) {
                        AxisValueLabel(anchor: .leading, collisionResolution: .disabled, horizontalSpacing: 8) {
                            Text(label.time, style: .time).font(.caption2).monospacedDigit().hidden()
                        }
                    }
                }
            }
            .chartBackground { proxy in
                GeometryReader { area in
                    if let anchor = proxy.plotFrame {
                        let plot = area[anchor]
                        let candidates = labels.compactMap { label in
                            proxy.position(forY: label.hour).map { (label: label, y: plot.minY + $0) }
                        }
                        let averages = candidates.filter { !$0.label.isGuide }
                        let rows = candidates.filter { row in
                            guard row.label.isGuide else { return true }
                            guard let top = averages.first, let bottom = averages.last else { return false }
                            return row.y >= max(top.y, plot.minY + rowHeight / 2) + rowHeight
                                && row.y <= min(bottom.y, plot.maxY - rowHeight / 2) - rowHeight
                        }
                        let centers = Self.labelCenters(rows.map(\.y), in: plot, rowHeight: rowHeight)
                        ForEach(rows.indices, id: \.self) { index in
                            let row = rows[index]
                            let center = centers[index]
                            if row.label.isGuide {
                                Path { path in
                                    path.move(to: CGPoint(x: plot.minX, y: row.y))
                                    path.addLine(to: CGPoint(x: plot.maxX, y: row.y))
                                }
                                .stroke(Color.gray.opacity(0.3), lineWidth: 0.75)
                            }
                            if abs(center - row.y) > 1 {
                                Path { path in
                                    path.move(to: CGPoint(x: plot.maxX, y: row.y))
                                    path.addLine(to: CGPoint(x: plot.maxX + 6, y: center))
                                }
                                .stroke(row.label.color.opacity(0.65), lineWidth: 1)
                            }
                            Text(row.label.time, style: .time)
                                .font(.caption2).monospacedDigit().foregroundStyle(row.label.color)
                                .fixedSize()
                                .frame(height: rowHeight)
                                .offset(x: plot.maxX + 8, y: center - rowHeight / 2)
                        }
                    }
                }
                .allowsHitTesting(false)
            }
    }

    // Positions arrive from top to bottom. Move labels only when they collide or reach an edge.
    static func labelCenters(_ positions: [CGFloat], in plot: CGRect, rowHeight: CGFloat) -> [CGFloat] {
        guard !positions.isEmpty else { return [] }
        var centers = positions
        var next = plot.minY + rowHeight / 2
        for i in centers.indices {
            centers[i] = max(centers[i], next)
            next = centers[i] + rowHeight
        }
        next = plot.maxY - rowHeight / 2
        for i in centers.indices.reversed() {
            centers[i] = min(centers[i], next)
            next = centers[i] - rowHeight
        }
        return centers
    }
}

private struct NightChartAxis: ViewModifier {
    let nights: [TrendNight]

    var select: ((Int) -> Void)? = nil

    @ScaledMetric(relativeTo: .caption2) private var dateRowHeight: CGFloat = 20

    func body(content: Content) -> some View {
        let ticks = nights.indices.filter { nights.count <= 7 || $0.isMultiple(of: 6) || $0 == nights.count - 1 }
        content
            .chartXScale(domain: -0.5...(Double(nights.count) - 0.5))
            .chartXAxis(.hidden)
            .chartOverlay { proxy in
                GeometryReader { area in
                    if let anchor = proxy.plotFrame {
                        let plot = area[anchor]
                        ForEach(ticks, id: \.self) { index in
                            if let x = proxy.position(forX: Double(index)) {
                                Text(nights[index].date, format: .dateTime.day())
                                    .font(.caption2).foregroundStyle(.secondary)
                                    .fixedSize()
                                    .position(x: plot.minX + x, y: plot.maxY + dateRowHeight / 2)
                                    .allowsHitTesting(false)
                            }
                        }
                        if let select {
                            Rectangle().fill(.clear).contentShape(Rectangle())
                                .frame(width: plot.width, height: plot.height)
                                .onTapGesture { tap in
                                    if let day: Double = proxy.value(atX: tap.x) {
                                        select(min(nights.count - 1, max(0, Int(day.rounded()))))
                                    }
                                }
                                .position(x: plot.midX, y: plot.midY)
                        }
                    }
                }
            }
            .padding(.bottom, dateRowHeight)
            .frame(height: 155)
        if let first = nights.first, let last = nights.last {
            Text("\(first.date, format: .dateTime.month(.abbreviated).day()) – \(last.date, format: .dateTime.month(.abbreviated).day())")
                .font(.caption).foregroundStyle(muted)
                .frame(maxWidth: .infinity)
        }
    }
}
