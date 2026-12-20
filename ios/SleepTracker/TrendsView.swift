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
            .background(AmbientBackground())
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

    private static let emeraldTop = Color(red: 0.29, green: 0.87, blue: 0.50)
    private static let emeraldBot = Color(red: 0.06, green: 0.73, blue: 0.51)
    private static let amberTop = Color(red: 0.99, green: 0.83, blue: 0.30)
    private static let amberBot = Color(red: 0.96, green: 0.62, blue: 0.04)
    private static let roseTop = Color(red: 0.98, green: 0.44, blue: 0.52)
    private static let roseBot = Color(red: 0.88, green: 0.11, blue: 0.28)
    private static let ratingIndigo = Color(red: 0.51, green: 0.55, blue: 0.97)
    private static let ratingDeep = Color(red: 0.39, green: 0.40, blue: 0.95)
    private static let ratingLight = Color(red: 0.65, green: 0.71, blue: 0.99)
    private static let bedPurple = Color(red: 0.48, green: 0.42, blue: 1.0)
    private static let bedMid = Color(red: 0.55, green: 0.50, blue: 1.0)
    private static let wakeAmber = Color(red: 1.0, green: 0.70, blue: 0.28)
    private static let chartGrid = Color(red: 0.77, green: 0.80, blue: 1.0).opacity(0.08)
    private static let avgLineColor = Color(red: 0.88, green: 0.91, blue: 1.0).opacity(0.42)

    private func luminousBarGradient(top: Color, bottom: Color, opacity: Double) -> LinearGradient {
        LinearGradient(
            stops: [
                .init(color: top.opacity(0.98 * opacity), location: 0.0),
                .init(color: bottom.opacity(0.72 * opacity), location: 0.55),
                .init(color: bottom.opacity(0.18 * opacity), location: 1.0)
            ],
            startPoint: .top,
            endPoint: .bottom
        )
    }

    private func durationGradient(for seconds: TimeInterval, opacity: Double) -> LinearGradient {
        switch seconds / 3_600 {
        case ..<6: luminousBarGradient(top: Self.roseTop, bottom: Self.roseBot, opacity: opacity)
        case ..<7: luminousBarGradient(top: Self.amberTop, bottom: Self.amberBot, opacity: opacity)
        default: luminousBarGradient(top: Self.emeraldTop, bottom: Self.emeraldBot, opacity: opacity)
        }
    }

    private func soundGradient(for count: Double, opacity: Double) -> LinearGradient {
        switch count {
        case 0: luminousBarGradient(top: Self.emeraldTop, bottom: Self.emeraldBot, opacity: opacity)
        case ...5: luminousBarGradient(top: Self.amberTop, bottom: Self.amberBot, opacity: opacity)
        default: luminousBarGradient(top: Self.roseTop, bottom: Self.roseBot, opacity: opacity)
        }
    }

    private func durationCard(_ nights: [TrendNight], tracked: [TrendNight]) -> some View {
        let average = tracked.reduce(0) { $0 + $1.duration } / Double(tracked.count)
        let cornerRadius: CGFloat = days <= 7 ? 7 : 3

        return trendCard("Sleep duration", help: "Total recorded time per night (excluding mic gaps). Dashed line = average.\n\nGreen: 7h+ · Yellow: 6–7h · Red: under 6h") {
            averageRow("Avg. · \(tracked.count)/\(days) nights") {
                SleepDurationValue(seconds: average).font(.title)
            }

            Chart {
                ForEach(nights.indices, id: \.self) { index in
                    if nights[index].duration > 0 {
                        let opacity = selection?.chart != .duration || selection?.day == index ? 1.0 : 0.32
                        nightBar(at: index, value: nights[index].duration / 3_600, axis: "Sleep duration in hours")
                            .foregroundStyle(durationGradient(for: nights[index].duration, opacity: opacity))
                            .clipShape(UnevenRoundedRectangle(
                                topLeadingRadius: cornerRadius,
                                bottomLeadingRadius: 0,
                                bottomTrailingRadius: 0,
                                topTrailingRadius: cornerRadius
                            ))
                            .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                            .accessibilityValue(durationText(nights[index].duration))
                    }
                }
                RuleMark(y: .value("Average hours", average / 3_600))
                    .lineStyle(StrokeStyle(lineWidth: 1.2, dash: [4, 4]))
                    .foregroundStyle(Self.avgLineColor)
                    .accessibilityHidden(true)
            }
            .chartYScale(domain: 0...max(1, (tracked.map(\.duration).max() ?? 0) / 3_600 * 1.1))
            .chartYAxis {
                AxisMarks { value in
                    AxisGridLine(stroke: StrokeStyle(lineWidth: 1)).foregroundStyle(Self.chartGrid)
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
        let cornerRadius: CGFloat = days <= 7 ? 7 : 3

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
                            let opacity = selection?.chart != .sounds || selection?.day == index ? 1.0 : 0.32
                            if count > 0 {
                                nightBar(at: index, value: Double(count), axis: "Episodes")
                                    .foregroundStyle(soundGradient(for: Double(count), opacity: opacity))
                                    .clipShape(UnevenRoundedRectangle(
                                        topLeadingRadius: cornerRadius,
                                        bottomLeadingRadius: 0,
                                        bottomTrailingRadius: 0,
                                        topTrailingRadius: cornerRadius
                                    ))
                                    .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                                    .accessibilityValue(String(count))
                            } else {
                                PointMark(x: .value("Night", Double(index)), y: .value("Episodes", 0.0))
                                    .foregroundStyle(Self.emeraldTop.opacity(opacity))
                                    .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                                    .accessibilityValue("0 episodes")
                            }
                        }
                    }
                    RuleMark(y: .value("Average episodes per night", average))
                        .lineStyle(StrokeStyle(lineWidth: 1.2, dash: [4, 4]))
                        .foregroundStyle(Self.avgLineColor)
                        .accessibilityHidden(true)
                }
                .chartYScale(domain: 0...Double(maximum) * 1.1)
                .chartYAxis {
                    AxisMarks(values: .stride(by: max(1, ceil(Double(maximum) / 4)))) {
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 1)).foregroundStyle(Self.chartGrid)
                        AxisValueLabel()
                    }
                }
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
        let ratedPoints: [(index: Int, rating: Double)] = nights.indices.compactMap { i in
            nights[i].restedRating.map { (i, $0) }
        }
        return trendCard("Rested rating", help: "Your morning check-in ratings (1–5). Dashed line = average of rated nights.") {
            if ratings.isEmpty {
                Text("Add a sleep rating to chart how rested you feel.")
                    .font(.subheadline).foregroundStyle(muted)
            } else {
                let average = ratings.reduce(0, +) / Double(ratings.count)
                averageRow("Avg. · \(ratings.count) rated \(ratings.count == 1 ? "night" : "nights")") {
                    Text(average, format: .number.precision(.fractionLength(1)))
                        .font(.title.bold())
                        .monospacedDigit()
                        .foregroundStyle(Self.ratingIndigo)
                }
                Chart {
                    RuleMark(y: .value("Average rating", average))
                        .lineStyle(StrokeStyle(lineWidth: 1.1, dash: [4, 4]))
                        .foregroundStyle(Self.avgLineColor.opacity(0.85))
                        .accessibilityHidden(true)
                    ForEach(ratedPoints, id: \.index) { pt in
                        PointMark(x: .value("Night", Double(pt.index)), y: .value("Rested rating", pt.rating))
                            .foregroundStyle(.clear)
                            .accessibilityLabel(nights[pt.index].date.formatted(date: .abbreviated, time: .omitted))
                            .accessibilityValue(pt.rating.formatted(.number.precision(.fractionLength(0...1))))
                    }
                }
                .chartYScale(domain: 0.5...5.5)
                .chartYAxis {
                    AxisMarks(values: [1, 3, 5]) {
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 1)).foregroundStyle(Self.chartGrid)
                        AxisValueLabel()
                    }
                }
                .chartOverlay { proxy in
                    RestedSplineOverlay(
                        proxy: proxy,
                        points: ratedPoints,
                        selectedDay: selection?.chart == .rested ? selection?.day : nil,
                        isWeek: days <= 7
                    )
                    .allowsHitTesting(false)
                }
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
        let lower = floor((bounds.min() ?? 21) / 2) * 2 - 0.5
        let upper = ceil((bounds.max() ?? 33) / 2) * 2 + 0.5

        let bedtimes = nights.compactMap { $0.sessions.map(\.startedAt).min() }
        let wakeTimes = nights.compactMap { night -> Double? in
            guard let first = night.sessions.map(\.startedAt).min(),
                  let last = night.sessions.map(\.endedAt).max() else { return nil }
            return timingHour(last, relativeTo: first)
        }

        let averageBedtime = bedtimes.map { timingHour($0, relativeTo: $0) }.mean.map { ($0 * 60).rounded() / 60 }
        let averageWakeUp = wakeTimes.mean.map { ($0 * 60).rounded() / 60 }

        let span = max(2, upper - lower)
        let hourStep: Double = [2, 3, 4, 6].first { span / Double($0) <= 5 } ?? 6
        let firstTick = ceil(lower / hourStep) * hourStep
        var tickHours: [Double] = []
        var h = firstTick
        while h <= upper + 0.01 {
            tickHours.append(h)
            h += hourStep
        }

        let pillHalfWidth: Double = days <= 7 ? 0.24 : 0.28
        let capsuleGrad = LinearGradient(
            stops: [
                .init(color: Self.bedPurple.opacity(0.95), location: 0.0),
                .init(color: Self.bedMid.opacity(0.72), location: 0.55),
                .init(color: Self.wakeAmber.opacity(0.88), location: 1.0)
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        let goalBandGrad = LinearGradient(
            stops: [
                .init(color: Self.bedPurple.opacity(0.11), location: 0.0),
                .init(color: Self.bedMid.opacity(0.05), location: 0.5),
                .init(color: Self.wakeAmber.opacity(0.11), location: 1.0)
            ],
            startPoint: .top,
            endPoint: .bottom
        )

        return trendCard("Bedtime consistency", help: "Each capsule spans your bedtime (purple) to wake-up (amber). Dashed lines = typical bedtime and wake-up; shaded band = your goal window (when enabled in Settings).") {
            if sessions.isEmpty {
                Text("Record a session to see start and end times.")
                    .font(.subheadline).foregroundStyle(muted)
            } else {
                HStack(spacing: 18) {
                    timingStat(title: "Typical bedtime", dot: Self.bedPurple, valueColor: Self.ratingLight, hours: averageBedtime)
                    Rectangle()
                        .fill(Color.white.opacity(0.12))
                        .frame(width: 1, height: 30)
                    timingStat(title: "Typical wake-up", dot: Self.wakeAmber, valueColor: Self.amberTop, hours: averageWakeUp)
                    Spacer(minLength: 0)
                }

                Chart {
                    if sleepSchedule.enabled {
                        RectangleMark(
                            xStart: .value("Night", -0.5),
                            xEnd: .value("Night", Double(nights.count) - 0.5),
                            yStart: .value("Goal end", -wakeGoalHour),
                            yEnd: .value("Goal start", -goal)
                        )
                        .foregroundStyle(goalBandGrad)
                        .accessibilityHidden(true)

                        RuleMark(y: .value("Bedtime goal", -goal))
                            .lineStyle(StrokeStyle(lineWidth: 0.9))
                            .foregroundStyle(Self.bedPurple.opacity(0.32))
                            .accessibilityHidden(true)

                        RuleMark(y: .value("Wake-up goal", -wakeGoalHour))
                            .lineStyle(StrokeStyle(lineWidth: 0.9))
                            .foregroundStyle(Self.wakeAmber.opacity(0.32))
                            .accessibilityHidden(true)
                    }

                    ForEach(nights.indices, id: \.self) { index in
                        let opacity = selection?.chart != .timing || selection?.day == index ? 1.0 : 0.30
                        ForEach(nights[index].sessions) { session in
                            let startH = timingHour(session.startedAt, relativeTo: session.startedAt)
                            let endH = max(startH + 0.35, timingHour(session.endedAt, relativeTo: session.startedAt))
                            RectangleMark(
                                xStart: .value("Night", Double(index) - pillHalfWidth),
                                xEnd: .value("Night", Double(index) + pillHalfWidth),
                                yStart: .value("Wake-up", -endH),
                                yEnd: .value("Bedtime", -startH)
                            )
                            .foregroundStyle(capsuleGrad)
                            .opacity(opacity)
                            .clipShape(Capsule())
                            .accessibilityLabel(nights[index].date.formatted(date: .abbreviated, time: .omitted))
                            .accessibilityValue("\(session.startedAt.formatted(date: .omitted, time: .shortened)) to \(session.endedAt.formatted(date: .omitted, time: .shortened))")
                        }
                    }

                    if let averageBedtime {
                        RuleMark(y: .value("Typical bedtime", -averageBedtime))
                            .lineStyle(StrokeStyle(lineWidth: 1.2, dash: [5, 4]))
                            .foregroundStyle(Self.ratingLight.opacity(0.75))
                            .accessibilityHidden(true)
                    }
                    if let averageWakeUp {
                        RuleMark(y: .value("Typical wake-up", -averageWakeUp))
                            .lineStyle(StrokeStyle(lineWidth: 1.2, dash: [5, 4]))
                            .foregroundStyle(Self.amberTop.opacity(0.75))
                            .accessibilityHidden(true)
                    }
                }
                .chartYScale(domain: -upper ... -lower)
                .chartYAxis {
                    AxisMarks(position: .trailing, values: tickHours.map { -$0 }) { tick in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 1)).foregroundStyle(Self.chartGrid)
                        if let negHour = tick.as(Double.self),
                           let time = localCalendar.clockTime(minutes: (Int((-negHour * 60).rounded()) % 1440 + 1440) % 1440) {
                            AxisValueLabel {
                                Text(time, style: .time)
                                    .font(.caption2)
                                    .monospacedDigit()
                            }
                        }
                    }
                }
                .modifier(NightChartAxis(nights: nights) { toggleSelection(.timing, day: $0) })

                if let selection, selection.chart == .timing, nights.indices.contains(selection.day) {
                    sessionLinks(for: nights[selection.day])
                }
            }
        }
    }

    private func timingStat(title: String, dot: Color, valueColor: Color, hours: Double?) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 5) {
                Circle().fill(dot).frame(width: 7, height: 7)
                Text(title).font(.caption).foregroundStyle(muted)
            }
            if let hours, let time = localCalendar.clockTime(minutes: (Int((hours * 60).rounded()) % 1440 + 1440) % 1440) {
                Text(time, style: .time)
                    .font(.title3.bold())
                    .monospacedDigit()
                    .foregroundStyle(valueColor)
            } else {
                Text("—").font(.title3.bold()).foregroundStyle(muted)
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
        .glassCard(cornerRadius: 18)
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

private struct RestedSplineOverlay: View {
    let proxy: ChartProxy
    let points: [(index: Int, rating: Double)]
    let selectedDay: Int?
    let isWeek: Bool

    private static let indigo = Color(red: 0.51, green: 0.55, blue: 0.97)
    private static let deep = Color(red: 0.39, green: 0.40, blue: 0.95)
    private static let light = Color(red: 0.65, green: 0.71, blue: 0.99)
    private static let dotCenter = Color(red: 0.05, green: 0.055, blue: 0.095)

    var body: some View {
        GeometryReader { area in
            if let anchor = proxy.plotFrame {
                let plot = area[anchor]
                let coords: [(index: Int, pt: CGPoint)] = points.compactMap { item in
                    guard let px = proxy.position(forX: Double(item.index)),
                          let py = proxy.position(forY: item.rating) else { return nil }
                    return (item.index, CGPoint(x: plot.minX + px, y: plot.minY + py))
                }
                if !coords.isEmpty {
                    let ext: CGFloat = isWeek ? 20 : 12
                    let firstPt = coords.first!.pt
                    let lastPt = coords.last!.pt
                    let spanX0 = max(plot.minX, firstPt.x - ext)
                    let spanX1 = min(plot.maxX, lastPt.x + ext)
                    let linePath = splinePath(coords.map(\.pt))

                    ZStack {
                        if coords.count > 1 {
                            let areaPath = featheredAreaPath(coords.map(\.pt), spanX0: spanX0, spanX1: spanX1, baselineY: plot.maxY)
                            areaPath
                                .fill(
                                    LinearGradient(
                                        stops: [
                                            .init(color: Self.indigo.opacity(0.34), location: 0.0),
                                            .init(color: Self.deep.opacity(0.08), location: 0.75),
                                            .init(color: Self.deep.opacity(0.0), location: 1.0)
                                        ],
                                        startPoint: UnitPoint(x: 0.5, y: plot.minY / max(1, area.size.height)),
                                        endPoint: UnitPoint(x: 0.5, y: plot.maxY / max(1, area.size.height))
                                    )
                                )
                                .mask {
                                    Rectangle()
                                        .fill(
                                            LinearGradient(
                                                stops: [
                                                    .init(color: .clear, location: 0.0),
                                                    .init(color: .white, location: 0.14),
                                                    .init(color: .white, location: 0.86),
                                                    .init(color: .clear, location: 1.0)
                                                ],
                                                startPoint: .leading,
                                                endPoint: .trailing
                                            )
                                        )
                                        .frame(width: max(1, spanX1 - spanX0), height: plot.height)
                                        .position(x: (spanX0 + spanX1) / 2, y: plot.midY)
                                }

                            linePath
                                .stroke(
                                    LinearGradient(
                                        stops: [
                                            .init(color: Self.deep.opacity(0.72), location: 0.0),
                                            .init(color: Self.indigo, location: 0.18),
                                            .init(color: Self.light, location: 0.82),
                                            .init(color: Self.indigo.opacity(0.72), location: 1.0)
                                        ],
                                        startPoint: .leading,
                                        endPoint: .trailing
                                    ),
                                    style: StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round)
                                )
                                .shadow(color: Self.indigo.opacity(0.42), radius: 4, y: 1)
                        }

                        ForEach(coords, id: \.index) { item in
                            let active = selectedDay == item.index
                            let dimmed = selectedDay != nil && !active
                            let radius: CGFloat = isWeek ? (active ? 6.0 : 4.6) : (active ? 5.0 : 3.6)
                            let ringWidth: CGFloat = isWeek ? 2.1 : 1.8
                            ZStack {
                                Circle()
                                    .fill(Self.indigo.opacity(active ? 0.30 : 0.16))
                                    .frame(width: (radius + 4) * 2, height: (radius + 4) * 2)
                                Circle()
                                    .fill(Self.dotCenter)
                                    .overlay(Circle().stroke(Self.indigo, lineWidth: ringWidth))
                                    .frame(width: radius * 2, height: radius * 2)
                            }
                            .opacity(dimmed ? 0.35 : 1)
                            .position(item.pt)
                        }
                    }
                }
            }
        }
    }

    private func splinePath(_ pts: [CGPoint]) -> Path {
        var path = Path()
        guard let first = pts.first else { return path }
        path.move(to: first)
        for i in 0..<(pts.count - 1) {
            let p0 = pts[i], p1 = pts[i + 1]
            let midX = (p0.x + p1.x) / 2
            path.addCurve(to: p1, control1: CGPoint(x: midX, y: p0.y), control2: CGPoint(x: midX, y: p1.y))
        }
        return path
    }

    private func featheredAreaPath(_ pts: [CGPoint], spanX0: CGFloat, spanX1: CGFloat, baselineY: CGFloat) -> Path {
        var path = Path()
        guard let first = pts.first, let last = pts.last else { return path }
        path.move(to: CGPoint(x: spanX0, y: first.y))
        path.addLine(to: first)
        for i in 0..<(pts.count - 1) {
            let p0 = pts[i], p1 = pts[i + 1]
            let midX = (p0.x + p1.x) / 2
            path.addCurve(to: p1, control1: CGPoint(x: midX, y: p0.y), control2: CGPoint(x: midX, y: p1.y))
        }
        path.addLine(to: CGPoint(x: spanX1, y: last.y))
        path.addLine(to: CGPoint(x: spanX1, y: baselineY))
        path.addLine(to: CGPoint(x: spanX0, y: baselineY))
        path.closeSubpath()
        return path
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
