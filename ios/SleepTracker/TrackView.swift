import AlarmKit
import SwiftUI

struct TrackView: View {
    @EnvironmentObject private var model: SessionModel
    @State private var confirmEnd = false
    @State private var alarm: Date?
    @State private var draft: Date?
    @State private var savingAlarm = false
    private var schedule = SleepSchedule()
    let finished: (Night) -> Void

    private var listening: Bool { model.startedAt != nil && model.pausedReason == nil }
    private var busy: Bool { model.isBusy || model.managingAudio || model.analyzingID != nil }

    private let bedtimeGoalColor = Color(red: 0.48, green: 0.42, blue: 1.0)
    private let wakeGoalColor = Color(red: 1.0, green: 0.70, blue: 0.28)

    var body: some View {
        NavigationStack {
            GeometryReader { geometry in
                let height = max(0, geometry.size.height)
                let diameter = max(0, min(370, geometry.size.width, height * 0.54))
                let remainingHeight = max(0, height - diameter)
                let topSpace = remainingHeight * 0.14
                let bottomSpace = remainingHeight - topSpace

                VStack(spacing: 0) {
                    Color.clear.frame(height: topSpace)
                    dial(diameter: diameter)
                    ScrollView {
                        VStack(spacing: 18) {
                            if draft == nil {
                                scheduleSummary
                            }
                            if let reason = model.pausedReason {
                                VStack {
                                    Text(reason).font(.footnote).foregroundStyle(muted)
                                    Button("Resume listening") { model.resumeRecording() }
                                        .disabled(busy)
                                }
                                .multilineTextAlignment(.center)
                            }
                            if #available(iOS 26, *) {
                                WakeAlarmControl(alarm: $alarm, draft: $draft, saving: $savingAlarm, defaultTime: defaultAlarmTime)
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.top, 52)
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .frame(height: bottomSpace)
                }
                .frame(maxWidth: .infinity)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AmbientBackground())
            .navigationTitle("Sleep Tracker")
            .navigationBarTitleDisplayMode(.large)
        }
        .toolbarBackground(nightBackground, for: .tabBar)
        .toolbarBackground(.visible, for: .tabBar)
        .onChange(of: alarm) { _, next in
            model.updateWakeAlarm(next)
        }
    }

    private var scheduleSummary: some View {
        let alarmTime = alarm.map { $0.formatted(date: .omitted, time: .shortened) } ?? "Set"
        let bedTime = schedule.enabled
            ? (Calendar.current.clockTime(minutes: schedule.bedtimeMinutes)?.formatted(date: .omitted, time: .shortened) ?? "Off")
            : "Off"
        let wakeTime = schedule.enabled
            ? (Calendar.current.clockTime(minutes: schedule.wakeMinutes)?.formatted(date: .omitted, time: .shortened) ?? "Off")
            : "Off"

        return HStack(spacing: 0) {
            summaryColumn(icon: "bed.double.fill", dot: schedule.enabled ? bedtimeGoalColor : nil, label: "Bedtime goal", value: bedTime)
            divider
            alarmSummaryColumn(value: alarmTime)
            divider
            summaryColumn(icon: "sunrise.fill", dot: schedule.enabled ? wakeGoalColor : nil, label: "Wake-up goal", value: wakeTime)
        }
        .frame(maxWidth: 420)
    }

    private var divider: some View {
        Rectangle()
            .fill(accent.opacity(0.18))
            .frame(width: 1, height: 92)
    }

    private func summaryColumn(icon: String, dot: Color?, label: String, value: String) -> some View {
        VStack(spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 20, weight: .medium))
                .foregroundStyle(accent)
            Text(label)
                .font(.caption)
                .foregroundStyle(muted)
                .overlay(alignment: .leading) {
                    if let dot {
                        Circle().fill(dot).frame(width: 7, height: 7).offset(x: -11)
                    }
                }
            Text(value)
                .font(.body.weight(.semibold))
                .monospacedDigit()
                .foregroundStyle(.white)
        }
        .lineLimit(1)
        .minimumScaleFactor(0.75)
        .padding(.vertical, 14)
        .frame(maxWidth: .infinity, minHeight: 118)
    }

    @ViewBuilder
    private func alarmSummaryColumn(value: String) -> some View {
        TimelineView(.everyMinute) { tick in
            let countdown = alarm.map { alarmCountdown(targetMinutes: clockMinutes($0), nowMinutes: clockMinutes(tick.date)) }
            let content = VStack(spacing: 9) {
                Image(systemName: "alarm")
                    .font(.system(size: 22, weight: .medium))
                    .foregroundStyle(accent)
                Text("Alarm")
                    .font(.caption)
                    .foregroundStyle(muted)
                HStack(spacing: 4) {
                    Text(value)
                        .font(alarm == nil ? .body.weight(.semibold) : .title3.weight(.bold))
                        .monospacedDigit()
                        .foregroundStyle(alarm == nil ? accent : .white)
                    if #available(iOS 26, *) {
                        Image(systemName: "pencil")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(accent.opacity(0.85))
                    }
                }
                if let countdown {
                    Text(countdown)
                        .font(.caption2.weight(.medium))
                        .monospacedDigit()
                        .foregroundStyle(accent)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(accent.opacity(0.12), in: Capsule())
                }
            }
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .padding(.vertical, 16)
            .padding(.horizontal, 8)
            .frame(maxWidth: .infinity, minHeight: 146)

            if #available(iOS 26, *) {
                Button { draft = alarm ?? defaultAlarmTime } label: {
                    content
                        .background(
                            LinearGradient(colors: [Color(red: 0.13, green: 0.16, blue: 0.28).opacity(0.45), surface],
                                           startPoint: .top, endPoint: .bottom),
                            in: RoundedRectangle(cornerRadius: 20)
                        )
                        .overlay(RoundedRectangle(cornerRadius: 20).strokeBorder(accent.opacity(0.30), lineWidth: 1))
                }
                .buttonStyle(.plain)
                .padding(.horizontal, 4)
                .accessibilityLabel(alarm == nil ? "Set wake-up alarm" : "Edit wake-up alarm, \(value), \(countdown ?? "")")
            } else {
                content
            }
        }
    }

    private func alarmCountdown(targetMinutes: Int, nowMinutes: Int) -> String {
        var diff = (targetMinutes - nowMinutes + 1440) % 1440
        if diff == 0 { diff = 1440 }
        let hours = diff / 60
        let mins = diff % 60
        if hours == 0 { return "in \(mins)m" }
        if mins == 0 { return "in \(hours)h" }
        return "in \(hours)h \(mins)m"
    }

    private func dial(diameter: CGFloat) -> some View {
        ZStack {
            ClockFace(listening: listening,
                      alarmMinutes: (draft ?? alarm).map(clockMinutes),
                      bedGoalMinutes: schedule.enabled ? schedule.bedtimeMinutes : nil,
                      wakeGoalMinutes: schedule.enabled ? schedule.wakeMinutes : nil,
                      bedGoalColor: bedtimeGoalColor,
                      wakeGoalColor: wakeGoalColor)

            if let draft {
                TimelineView(.everyMinute) { tick in
                    VStack(spacing: 4) {
                        Text(draft.formatted(date: .omitted, time: .shortened))
                            .font(.system(size: diameter * 0.13, weight: .medium))
                            .monospacedDigit()
                            .minimumScaleFactor(0.65)
                        Text(alarmCountdown(targetMinutes: clockMinutes(draft), nowMinutes: clockMinutes(tick.date)))
                            .font(.footnote.weight(.medium))
                            .monospacedDigit()
                            .foregroundStyle(accent)
                        Text("Wake-up alarm").font(.caption).foregroundStyle(muted)
                    }
                    .lineLimit(1)
                    .frame(width: diameter * 0.55)
                }
            } else {
                recordingButton(diameter: diameter)
            }

            if #available(iOS 26, *),
               let handleTime = draft ?? alarm {
                AlarmHandle(time: handleTime, diameter: diameter) { draft = $0 }
                    .allowsHitTesting(!savingAlarm)
            }
        }
        .frame(width: diameter, height: diameter)
        .coordinateSpace(name: "alarmDial")
    }

    private var defaultAlarmTime: Date {
        Calendar.current.clockTime(minutes: schedule.wakeMinutes) ?? .now
    }

    private func recordingButton(diameter: CGFloat) -> some View {
        Button {
            if model.startedAt != nil {
                confirmEnd = true
            } else {
                Task { await model.start() }
            }
        } label: {
            VStack(spacing: 8) {
                MoonLogo()
                    .fill(accent)
                    .frame(width: diameter * (listening ? 0.19 : 0.24),
                           height: diameter * (listening ? 0.19 : 0.24))
                if model.isBusy {
                    ProgressView()
                } else if let start = model.startedAt {
                    Text(listening ? "Listening" : "Paused")
                    Text(start, style: .timer)
                        .monospacedDigit()
                        .foregroundStyle(accent)
                    if listening {
                        Text("Tap to stop").font(.footnote).foregroundStyle(muted)
                    }
                } else {
                    Text(model.analyzingID != nil ? "Analyzing…" : "Tap to start")
                        .foregroundStyle(muted)
                }
            }
            .frame(width: diameter * 0.57, height: diameter * 0.57)
            .multilineTextAlignment(.center)
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(busy)
        .accessibilityLabel(model.startedAt == nil ? "Start listening" : "End session")
        .accessibilityValue(model.startedAt == nil ? "" : (listening ? "Listening" : "Recording paused"))
        .confirmationDialog("End this sleep session?", isPresented: $confirmEnd, titleVisibility: .visible) {
            Button("End session", role: .destructive) {
                Task { if let night = await model.finish() { finished(night) } }
            }
            Button("Keep session", role: .cancel) {}
        }
    }
}

// Crescent and four-point star from the app icon, scaled to the dial.
private struct MoonLogo: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: 0.33, y: 0.07))
        path.addQuadCurve(to: CGPoint(x: 0.95, y: 0.79), control: CGPoint(x: 0.06, y: 0.92))
        path.addCurve(to: CGPoint(x: 0.33, y: 0.07), control1: CGPoint(x: 0.45, y: 1.39), control2: CGPoint(x: -0.44, y: 0.58))
        path.move(to: CGPoint(x: 0.85, y: 0))
        path.addQuadCurve(to: CGPoint(x: 1, y: 0.15), control: CGPoint(x: 0.86, y: 0.14))
        path.addQuadCurve(to: CGPoint(x: 0.85, y: 0.30), control: CGPoint(x: 0.86, y: 0.16))
        path.addQuadCurve(to: CGPoint(x: 0.70, y: 0.15), control: CGPoint(x: 0.84, y: 0.16))
        path.addQuadCurve(to: CGPoint(x: 0.85, y: 0), control: CGPoint(x: 0.84, y: 0.14))
        return path.applying(CGAffineTransform(scaleX: rect.width, y: rect.height))
    }
}

private func clockMinutes(_ date: Date) -> Int {
    let calendar = Calendar.current
    return calendar.component(.hour, from: date) * 60 + calendar.component(.minute, from: date)
}

private func bandInset(_ diameter: CGFloat) -> CGFloat { diameter * 0.148 }

private struct ClockFace: View {
    var listening: Bool
    var alarmMinutes: Int?
    var bedGoalMinutes: Int?
    var wakeGoalMinutes: Int?
    var bedGoalColor: Color
    var wakeGoalColor: Color

    private var uses24Hour: Bool {
        !(DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: .current)?.contains("a") ?? false)
    }

    var body: some View {
        GeometryReader { geometry in
            let diameter = geometry.size.width
            ZStack {
                Circle().fill(RadialGradient(colors: [accent.opacity(0.10), nightBackground.opacity(0.26)],
                                             center: .center, startRadius: 0, endRadius: diameter / 2))
                Circle().strokeBorder(accent.opacity(listening ? 0.9 : 0.38), lineWidth: 1.2)
                    .shadow(color: listening ? accent : .clear, radius: 5)
                ForEach([0.42, 0.56], id: \.self) { scale in
                    Circle().stroke(accent.opacity(0.10)).scaleEffect(scale)
                }
                ForEach(0..<120, id: \.self) { tick in
                    let major = tick.isMultiple(of: 5)
                    let length: CGFloat = major ? 7 : 4
                    Capsule().fill(accent.opacity(major ? 0.9 : 0.45))
                        .frame(width: major ? 1.5 : 1, height: length)
                        .offset(y: -diameter / 2 + 3 + length / 2)
                        .rotationEffect(.degrees(Double(tick) * 3))
                }
                if let bedGoalMinutes {
                    goalTick(minutes: bedGoalMinutes, diameter: diameter, color: bedGoalColor)
                }
                if let wakeGoalMinutes {
                    goalTick(minutes: wakeGoalMinutes, diameter: diameter, color: wakeGoalColor)
                }
                ForEach([0, 6, 12, 18], id: \.self) { hour in
                    let angle = Double(hour) * .pi / 12
                    hourLabel(for: hour, diameter: diameter)
                        .offset(x: sin(angle) * diameter * 0.418, y: -cos(angle) * diameter * 0.418)
                }
                if let alarmMinutes {
                    TimelineView(.everyMinute) { tick in
                        let start = clockMinutes(tick.date)
                        let remaining = (alarmMinutes - start + 1440) % 1440
                        let inset = bandInset(diameter)
                        let width = diameter * 0.038
                        ZStack {
                            Circle().inset(by: inset)
                                .stroke(accent.opacity(0.17), lineWidth: width)
                            Circle().inset(by: inset)
                                .trim(from: 0, to: CGFloat(remaining) / 1440)
                                .stroke(accent, style: StrokeStyle(lineWidth: width, lineCap: .round))
                                .rotationEffect(.degrees(Double(start) / 4 - 90))
                            dialMarker(minutes: start, diameter: diameter,
                                       color: Color(red: 0.357, green: 0.424, blue: 1.0),
                                       systemImage: "moon.fill")
                            dialMarker(minutes: alarmMinutes, diameter: diameter,
                                       color: Color(red: 0.949, green: 0.824, blue: 0.608),
                                       systemImage: "alarm.fill")
                        }
                    }
                }
            }
        }
        .accessibilityHidden(true)
    }

    private func goalTick(minutes: Int, diameter: CGFloat, color: Color) -> some View {
        let length: CGFloat = 11
        return Capsule()
            .fill(color)
            .frame(width: 2.8, height: length)
            .offset(y: -diameter / 2 + 2 + length / 2)
            .rotationEffect(.degrees(Double(minutes) / 4))
    }

    private func hourLabel(for hour: Int, diameter: CGFloat) -> Text {
        let numberSize = diameter * 0.055
        if uses24Hour {
            return Text(String(hour)).font(.system(size: numberSize, weight: .semibold))
        }
        let number = hour % 12 == 0 ? "12" : String(hour % 12)
        let period = hour < 12 ? "AM" : "PM"
        return Text(number).font(.system(size: numberSize, weight: .semibold))
            + Text(" " + period).font(.system(size: diameter * 0.036, weight: .semibold))
    }

    private func dialMarker(minutes: Int, diameter: CGFloat, color: Color, systemImage: String) -> some View {
        let angle = Double(minutes) * .pi / 720
        let radius = diameter / 2 - bandInset(diameter)
        return ZStack {
            Circle().fill(color).frame(width: 26, height: 26)
            Image(systemName: systemImage)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(.white)
        }
        .offset(x: radius * sin(angle), y: -radius * cos(angle))
    }
}

private struct AlarmHandle: View {
    let time: Date
    let diameter: CGFloat
    let change: (Date) -> Void

    var body: some View {
        let angle = Double(clockMinutes(time)) * .pi / 720
        let radius = diameter / 2 - bandInset(diameter)
        Circle().fill(.clear)
            .frame(width: 48, height: 48)
            .contentShape(Circle())
            .gesture(DragGesture(minimumDistance: 2, coordinateSpace: .named("alarmDial"))
                .onChanged { moveHandle(to: $0.location, diameter: diameter) })
            .offset(x: radius * sin(angle), y: -radius * cos(angle))
            .accessibilityHidden(true)
    }

    private func moveHandle(to point: CGPoint, diameter: CGFloat) {
        let dx = point.x - diameter / 2
        let dy = point.y - diameter / 2
        guard hypot(dx, dy) > diameter / 4 else { return }
        let turns = atan2(dx, -dy) / (2 * .pi)
        let snapped = (Int((turns * 288).rounded()) * 5 + 1440) % 1440
        let current = clockMinutes(time)
        if snapped != current, let time = Calendar.current.clockTime(minutes: snapped) {
            change(time)
        }
    }
}

@available(iOS 26, *)
private struct WakeAlarmMetadata: AlarmMetadata {}

@available(iOS 26, *)
private struct WakeAlarmControl: View {
    private static let originalID = UUID(uuidString: "A52DA52E-F065-461F-B916-AE5782354FA7")!
    private static let alternateID = UUID(uuidString: "2024B00C-8133-4714-9886-42C739DF4654")!
    @Binding var alarm: Date?
    @Binding var draft: Date?
    @Binding var saving: Bool
    let defaultTime: Date
    @Environment(\.scenePhase) private var phase
    @State private var error: String?
    @State private var exactTime = false

    var body: some View {
        VStack(spacing: 0) {
            if draft != nil {
                VStack(spacing: 12) {
                    Button("Set exact time") { exactTime = true }
                        .frame(minHeight: 44)
                    HStack(spacing: 12) {
                        Button { draft = nil } label: {
                            Text("Cancel").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        Button { apply(remove: false) } label: {
                            Text("Save")
                                .foregroundStyle(nightBackground)
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(accent)
                    }
                    .controlSize(.large)
                    .frame(maxWidth: 260)
                    if alarm != nil {
                        Button("Remove alarm", role: .destructive) { apply(remove: true) }
                            .font(.footnote)
                            .frame(minHeight: 44)
                    }
                    if let error {
                        Text(error).font(.footnote).multilineTextAlignment(.center)
                    }
                }
            }
        }
        .sheet(isPresented: $exactTime) {
            if let selection = Binding($draft) {
                VStack {
                    DatePicker("Wake-up time", selection: selection, displayedComponents: .hourAndMinute)
                        .datePickerStyle(.wheel)
                        .labelsHidden()
                    Button("Done", systemImage: "checkmark") { exactTime = false }
                        .labelStyle(.iconOnly)
                        .controlSize(.large)
                        .buttonStyle(.borderedProminent)
                        .tint(accent)
                        .foregroundStyle(nightBackground)
                }
                .presentationDetents([.height(325)])
            }
        }
        .disabled(saving)
        .onChange(of: draft) { _, _ in error = nil }
        .task(id: phase) {
            guard phase == .active else { return }
            let manager = AlarmManager.shared
            refreshAlarm()
            for await _ in manager.alarmUpdates { refreshAlarm() }
        }
    }

    private func wakeAlarms() throws -> [Alarm] {
        try AlarmManager.shared.alarms.filter { $0.id == Self.originalID || $0.id == Self.alternateID }
    }

    private func currentWakeAlarm() throws -> Alarm? {
        let alarms = try wakeAlarms()
        let current = alarms.first { $0.id == Self.originalID } ?? alarms.first
        // Recover if the app closed between scheduling the replacement and retiring the old alarm.
        for extra in alarms where extra.id != current?.id {
            try AlarmManager.shared.cancel(id: extra.id)
        }
        return current
    }

    private func refreshAlarm() {
        guard !saving else { return }
        do {
            if case let .fixed(date) = try currentWakeAlarm()?.schedule {
                alarm = date
            } else {
                alarm = nil
            }
        } catch {
            // Keep the last known time until AlarmKit can be read again.
        }
    }

    private func apply(remove: Bool) {
        guard !saving, let selectedTime = draft else { return }
        saving = true
        Task { @MainActor in
            defer {
                saving = false
                refreshAlarm()
            }
            let manager = AlarmManager.shared
            do {
                if remove {
                    for existing in try wakeAlarms() { try manager.cancel(id: existing.id) }
                    alarm = nil
                } else {
                    guard try await manager.requestAuthorization() == .authorized else {
                        error = "Allow alarms for Sleep Tracker in iPhone Settings to set a wake-up alarm."
                        return
                    }
                    var time = Calendar.current.dateComponents([.hour, .minute], from: selectedTime)
                    time.second = 0
                    guard let next = Calendar.current.nextDate(after: .now, matching: time, matchingPolicy: .nextTime) else {
                        error = "Choose another wake-up time."
                        return
                    }
                    let alert: AlarmPresentation.Alert
                    if #available(iOS 26.1, *) {
                        alert = .init(title: "Wake up")
                    } else {
                        alert = .init(title: "Wake up", stopButton: .init(text: "Stop", textColor: .white, systemImageName: "stop.fill"))
                    }
                    let attributes = AlarmAttributes<WakeAlarmMetadata>(presentation: .init(alert: alert), tintColor: accent)
                    let old = try currentWakeAlarm()
                    if old?.schedule != .fixed(next) {
                        let newID = old?.id == Self.originalID ? Self.alternateID : Self.originalID
                        _ = try await manager.schedule(id: newID, configuration: .alarm(schedule: .fixed(next), attributes: attributes))
                        if let old {
                            do { try manager.cancel(id: old.id) }
                            catch {
                                // A one-time alarm may have fired while the replacement was being scheduled.
                                if try wakeAlarms().contains(where: { $0.id == old.id }) {
                                    try manager.cancel(id: newID)
                                    throw error
                                }
                            }
                        }
                    }
                    alarm = next
                }
                draft = nil
            } catch {
                self.error = remove ? "Couldn’t remove the alarm. Try again." : "Couldn’t save that wake-up time. Try again."
            }
        }
    }
}
