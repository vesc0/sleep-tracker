// Preferences for future recordings and tools for managing saved nights.
import SwiftUI
import UserNotifications

struct SleepSchedule: DynamicProperty {
    @AppStorage("bedtimeGoalEnabled") var enabled = false
    @AppStorage("bedtimeGoalMinutes") var bedtimeMinutes = 23 * 60
    @AppStorage("customWakeGoalMinutes") private var customWakeGoalMinutes = -1

    private var suggestedWakeMinutes: Int { (bedtimeMinutes + 8 * 60) % 1440 }
    var wakeMinutes: Int { customWakeGoalMinutes < 0 ? suggestedWakeMinutes : customWakeGoalMinutes }

    func setBedtime(minutes: Int) {
        if minutes != bedtimeMinutes {
            bedtimeMinutes = minutes
            customWakeGoalMinutes = -1
        }
    }

    func setWakeTime(minutes: Int) { customWakeGoalMinutes = minutes }
}

extension Calendar {
    func clockTime(minutes: Int) -> Date? {
        // A fixed winter date keeps clock labels independent of today's DST transition.
        guard let reference = self.date(from: DateComponents(year: 2026, month: 1, day: 15)) else { return nil }
        return self.date(bySettingHour: minutes / 60, minute: minutes % 60, second: 0, of: reference)
    }
}

private struct ReminderSchedule: Equatable {
    let enabled: Bool
    let minutes: Int
    let days: Int

    @MainActor
    func apply() async throws {
        let center = UNUserNotificationCenter.current()
        let identifiers = (1...7).map { "bedtime.\($0)" }
        try Task.checkCancellation()
        center.removePendingNotificationRequests(withIdentifiers: identifiers)
        guard enabled else { return }
        guard try await center.requestAuthorization(options: [.alert, .sound]) else {
            throw ReminderError.denied
        }
        let content = UNMutableNotificationContent()
        content.title = "Bedtime reminder"
        content.body = "Ready for bed? Open Sleep Tracker to start listening."
        content.sound = .default
        for day in 1...7 where days & (1 << (day - 1)) != 0 {
            try Task.checkCancellation()
            let date = DateComponents(hour: minutes / 60, minute: minutes % 60, weekday: day)
            let trigger = UNCalendarNotificationTrigger(dateMatching: date, repeats: true)
            try await center.add(.init(identifier: identifiers[day - 1], content: content, trigger: trigger))
        }
    }

    enum ReminderError: LocalizedError {
        case denied
        var errorDescription: String? { "Allow notifications for Sleep Tracker in iPhone Settings to receive reminders." }
    }
}

private struct SoundMenuRow: View {
    @AppStorage("detect.snoring") private var snoring = true
    @AppStorage("detect.speech") private var speech = true
    @AppStorage("detect.cough") private var cough = true

    private func isEnabled(_ sound: NightSound) -> Bool {
        switch sound {
        case .snoring: snoring
        case .speech: speech
        case .cough: cough
        }
    }

    private func toggle(_ sound: NightSound) {
        switch sound {
        case .snoring: snoring.toggle()
        case .speech: speech.toggle()
        case .cough: cough.toggle()
        }
    }

    private var summary: String {
        let active = NightSound.allCases.filter(isEnabled)
        if active.isEmpty { return "Off" }
        if active.count == NightSound.allCases.count { return "All" }
        return active.map(\.title).joined(separator: ", ")
    }

    var body: some View {
        HStack {
            Text("Sounds to detect")
            Spacer(minLength: 8)
            Menu {
                ForEach(NightSound.allCases, id: \.self) { sound in
                    Button {
                        toggle(sound)
                    } label: {
                        if isEnabled(sound) {
                            Label(sound.title, systemImage: "checkmark")
                        } else {
                            Text(sound.title)
                        }
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Text(summary)
                        .lineLimit(1)
                    Image(systemName: "chevron.up.chevron.down")
                        .font(.caption2)
                }
                .foregroundStyle(muted)
            }
            .menuActionDismissBehavior(.disabled)
        }
    }
}

struct SettingsView: View {
    private var sleepSchedule = SleepSchedule()
    @Environment(\.calendar) private var calendar
    @Environment(\.timeZone) private var timeZone
    @EnvironmentObject private var model: SessionModel
    @AppStorage("bedtimeReminder") private var reminder = false
    @AppStorage("reminderMinutes") private var minutes = 22 * 60 + 30
    @AppStorage("reminderDays") private var days = 127
    @AppStorage("autoResume") private var resume = true
    @AppStorage("keepFullAudio") private var full = false
    @AppStorage("recordingQuality") private var quality = RecordingQuality.preferred()
    @AppStorage("retentionDays") private var retention = 0
    @State private var reminderTask: Task<Void, Never>?
    @State private var clearDays = 30
    @State private var showCleanup = false
    @State private var cleanupMessage: String?
    @State private var exportID: UUID?
    @State private var includeAudio = true
    @State private var shared: ExportFile?

    private var schedule: ReminderSchedule { .init(enabled: reminder, minutes: minutes, days: days) }
    private var filesBusy: Bool { model.startedAt != nil || model.isBusy || model.analyzingID != nil || model.managingAudio }

    var body: some View {
        NavigationStack {
            Form {
                sleepScheduleSection
                reminderSection
                Section {
                    SoundMenuRow()
                    Toggle("Resume after interruptions", isOn: $resume)
                    Picker("Audio quality", selection: $quality) {
                        ForEach(RecordingQuality.allCases, id: \.self) { option in
                            Text(option.title).tag(option)
                        }
                    }
                    Toggle("Keep full recording", isOn: $full)
                } header: { Text("Recording") } footer: {
                    Text(full ? "New sessions keep the full recording and detected clips. Full audio uses about \(quality.megabytesPerHour) MB per recorded hour, plus clip storage." : "New sessions keep only detected clips after analysis.")
                }.listRowBackground(surface)
                storageSection
                exportSection
                Section {
                    NavigationLink("How Sleep Tracker works") {
                        howItWorks
                    }
                    NavigationLink("About") {
                        List {
                            LabeledContent("Version", value: bundleValue("CFBundleShortVersionString"))
                            LabeledContent("Build", value: bundleValue("CFBundleVersion"))
                            explanation("Release notes", "Added bedtime reminders, recording preferences, interruption recovery, audio retention, and session exports.")
                            Link("Send feedback on GitHub", destination: URL(string: "https://github.com/vesc0/sleep-tracker/issues")!)
                        }.listRowBackground(surface).navigationTitle("About").scrollContentBackground(.hidden).background(AmbientBackground())
                    }
                }.listRowBackground(surface)
            }
            .scrollContentBackground(.hidden)
            .background(AmbientBackground())
            .navigationTitle("Settings")
            .tint(accent)
            .task { await model.maintainAudio() }
            .onChange(of: retention) { _, _ in Task { await model.maintainAudio() } }
            .onChange(of: schedule) { _, next in
                let previous = reminderTask
                previous?.cancel()
                reminderTask = Task {
                    // Serialize edits so a slow notification request can't restore an old schedule.
                    await previous?.value
                    do { try await next.apply() }
                    catch where !Task.isCancelled {
                        reminder = false
                        model.problem = error.localizedDescription
                    } catch {}
                }
            }
            .sheet(item: $shared) { file in
                ExportPicker(file: file)
            }
        }
    }

    private var localCalendar: Calendar {
        var local = calendar
        local.timeZone = timeZone
        return local
    }

    private var sleepScheduleSection: some View {
        Section("Sleep Schedule") {
            Toggle("Bedtime goal", isOn: sleepSchedule.$enabled)
            if sleepSchedule.enabled {
                HStack(spacing: 6) {
                    goalPicker("Bedtime", selection: bedtimeGoal)
                    Spacer(minLength: 0)
                    goalPicker("Wake up", selection: wakeGoal)
                }
            }
        }.listRowBackground(surface)
    }

    private func goalPicker(_ title: String, selection: Binding<Date>) -> some View {
        HStack(spacing: 4) {
            Text(title).font(.subheadline).foregroundStyle(muted).lineLimit(1)
            DatePicker(title, selection: selection, displayedComponents: .hourAndMinute)
                .datePickerStyle(.compact)
                .labelsHidden()
        }
    }

    private var bedtimeGoal: Binding<Date> {
        Binding(
            get: { localCalendar.clockTime(minutes: sleepSchedule.bedtimeMinutes) ?? .now },
            set: {
                let parts = localCalendar.dateComponents([.hour, .minute], from: $0)
                let minutes = (parts.hour ?? 23) * 60 + (parts.minute ?? 0)
                sleepSchedule.setBedtime(minutes: minutes)
            }
        )
    }

    private var wakeGoal: Binding<Date> {
        Binding(
            get: { localCalendar.clockTime(minutes: sleepSchedule.wakeMinutes) ?? .now },
            set: {
                let parts = localCalendar.dateComponents([.hour, .minute], from: $0)
                sleepSchedule.setWakeTime(minutes: (parts.hour ?? 7) * 60 + (parts.minute ?? 0))
            }
        )
    }

    private var reminderSection: some View {
        Section("Bedtime reminder") {
            Toggle("Remind me", isOn: $reminder)
            if reminder {
                DatePicker("Time", selection: Binding(get: {
                    Calendar.current.date(bySettingHour: minutes / 60, minute: minutes % 60, second: 0, of: .now) ?? .now
                }, set: {
                    minutes = Calendar.current.component(.hour, from: $0) * 60 + Calendar.current.component(.minute, from: $0)
                }), displayedComponents: .hourAndMinute)
                HStack(spacing: 0) {
                    ForEach(0..<7) { index in
                        let day = (Calendar.current.firstWeekday - 1 + index) % 7
                        let bit = 1 << day
                        let selected = days & bit != 0
                        Button {
                            if days != bit { days ^= bit }
                        } label: {
                            Text(Calendar.current.veryShortStandaloneWeekdaySymbols[day])
                                .frame(maxWidth: .infinity, minHeight: 38)
                                .foregroundStyle(selected ? nightBackground : muted)
                                .background(selected ? accent : .clear, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(Calendar.current.weekdaySymbols[day])
                        .accessibilityAddTraits(selected ? .isSelected : [])
                    }
                }
            }
        }.listRowBackground(surface)
    }

    private var storageSection: some View {
        Section {
            LabeledContent("Recording storage", value: ByteCountFormatter.string(fromByteCount: model.audioStorage.bytes, countStyle: .file))
            Picker("Keep audio", selection: $retention) {
                Text("Until deleted").tag(0)
                Text("7 days").tag(7)
                Text("30 days").tag(30)
            }
            fileAction("Clear recordings…", symbol: "trash", disabled: filesBusy || model.audioStorage.clearableNights.isEmpty) {
                clearDays = 30
                showCleanup = true
            }
            .sheet(isPresented: $showCleanup) { cleanupSheet }
        } header: { Text("Storage") } footer: {
            Text("Retention applies to existing recordings when the app is open. Audio awaiting analysis is kept until analysis finishes.")
        }.listRowBackground(surface).disabled(filesBusy)
    }

    private var cleanupSheet: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Recording age", selection: $clearDays) {
                        Text("Older than 7 days").tag(7)
                        Text("Older than 30 days").tag(30)
                        Text("All ages").tag(0)
                    }
                    .pickerStyle(.inline)
                    .labelsHidden()
                }.listRowBackground(surface)
                Section {
                    Button(clearDays == 0 ? "Delete all analyzed audio" : "Delete audio older than \(clearDays) days", role: .destructive) {
                        let days = clearDays
                        Task {
                            if let count = await model.maintainAudio(clearOlderThan: days) {
                                switch count {
                                case 0: cleanupMessage = "No recordings matched the selected age."
                                case 1: cleanupMessage = "Deleted 1 audio file."
                                default: cleanupMessage = "Deleted \(count) audio files."
                                }
                            } else {
                                showCleanup = false
                            }
                        }
                    }
                    .disabled(filesBusy)
                } footer: {
                    Text("This permanently deletes audio from analyzed sessions. Session details and Trends stay available.")
                }.listRowBackground(surface)
            }
            .scrollContentBackground(.hidden)
            .background(AmbientBackground())
            .navigationTitle("Clear recordings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", systemImage: "xmark") { showCleanup = false }
                        .labelStyle(.iconOnly)
                        .disabled(model.managingAudio)
                }
            }
        }
        .interactiveDismissDisabled(model.managingAudio)
        .alert("Recording cleanup", isPresented: Binding(
            get: { cleanupMessage != nil }, set: { if !$0 { cleanupMessage = nil } }
        )) {
            Button("OK") { showCleanup = false }
        } message: {
            Text(cleanupMessage ?? "")
        }
        .presentationDetents([.medium, .large])
    }

    private var exportSection: some View {
        Section("Export data") {
            Picker("Sessions", selection: $exportID) {
                Text("All sessions").tag(nil as UUID?)
                ForEach(model.nights) { night in
                    Text(night.startedAt.formatted(date: .abbreviated, time: .standard)).tag(Optional(night.id))
                }
            }
            Toggle("Include available audio", isOn: $includeAudio)
            fileAction("Export to Files…", symbol: "square.and.arrow.up", disabled: filesBusy || model.nights.isEmpty) {
                Task {
                    do { shared = ExportFile(url: try await model.export(id: exportID, audio: includeAudio)) }
                    catch { model.problem = error.localizedDescription }
                }
            }
        }.listRowBackground(surface).disabled(filesBusy || model.nights.isEmpty)
        .onChange(of: model.nights.map(\.id)) { _, ids in
            if let exportID, !ids.contains(exportID) { self.exportID = nil }
        }
    }

    private func fileAction(_ title: LocalizedStringKey, symbol: String, disabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: symbol)
                .foregroundStyle(disabled ? Color.secondary : accent)
        }
        .tint(disabled ? Color.secondary : accent)
        .disabled(disabled)
    }

    private var howItWorks: some View {
        List {
            Section("Recording") {
                iconExplanation(
                    symbol: "moon.stars.fill",
                    tint: accent,
                    title: "Sleep duration",
                    text: "Counts the total time your iPhone was actively recording overnight, excluding any microphone gaps."
                )
                bulletListRow(
                    symbol: "mic.slash.fill",
                    tint: .orange,
                    title: "Interruptions & auto-resume",
                    items: [
                        "Calls, Siri, or other apps that play audio can pause microphone recording and show Paused on the Lock Screen and Dynamic Island.",
                        "With Resume after interruptions on, recording continues automatically after phone calls or Siri.",
                        "After closing other apps, iOS pauses background mic access — tap the Live Activity or reopen Sleep Tracker to resume automatically."
                    ]
                )
                iconExplanation(
                    symbol: "alarm.fill",
                    tint: Color(red: 1.0, green: 0.70, blue: 0.28),
                    title: "Live Activity & wake-up alarm",
                    text: "While tracking, your Lock Screen and Dynamic Island show elapsed time in bed alongside your wake-up alarm when one is set."
                )
            }
            Section("Sound detection") {
                iconExplanation(
                    symbol: "waveform.badge.magnifyingglass",
                    tint: Color(red: 0.41, green: 0.87, blue: 0.75),
                    title: "On-device analysis",
                    text: "Audio is analyzed privately on your iPhone after you end a session. Quiet room stretches are skipped automatically to finish faster. Keep the app open while it finishes, or resume anytime from History."
                )
                soundLegendRow(color: accent, label: "Snoring", detail: "Rhythmic snoring sounds grouped across short pauses.")
                soundLegendRow(color: Color(red: 0.41, green: 0.87, blue: 0.75), label: "Sleep talking", detail: "Speech, whispering, and quiet mumbling (may also pick up another person or a TV).")
                soundLegendRow(color: Color(red: 1.0, green: 0.65, blue: 0.37), label: "Coughing", detail: "Individual coughs and short cough clusters.")
                bulletListRow(
                    symbol: "list.bullet.rectangle",
                    tint: accent,
                    title: "Episodes",
                    items: [
                        "Only sounds you enabled in Settings are saved.",
                        "Nearby detections of the same sound are grouped into one episode you can play, relabel, or dismiss."
                    ]
                )
            }
            Section("Reading your results") {
                iconExplanation(
                    symbol: "chart.bar.xaxis",
                    tint: accent,
                    title: "Recording levels",
                    text: "Shows how quiet or loud your room was overnight (closer to 0 dBFS is louder). Place your iPhone in the same spot each night for consistent comparisons."
                )
                bulletListRow(
                    symbol: "chart.line.uptrend.xyaxis",
                    tint: Color(red: 0.48, green: 0.42, blue: 1.0),
                    title: "Trends & check-ins",
                    items: [
                        "Compare tags shows how your sleep differs on nights with vs. without a tag.",
                        "Rested rating averages only the nights you rated."
                    ]
                )
            }
            Section("Privacy & storage") {
                bulletListRow(
                    symbol: "lock.shield.fill",
                    tint: .blue,
                    title: "Everything stays on your iPhone",
                    items: [
                        "Audio never leaves your device and is excluded from cloud backups.",
                        "Turn on Keep full recording before a session to save the whole night.",
                        "Clearing old audio frees storage while keeping your History, stats, and Trends."
                    ]
                )
            }
        }
        .navigationTitle("How it works")
        .scrollContentBackground(.hidden)
        .background(AmbientBackground())
    }

    private func iconExplanation(symbol: String, tint: Color, title: String, text: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Image(systemName: symbol).font(.subheadline.weight(.semibold)).foregroundStyle(tint)
                Text(title).font(.headline)
            }
            Text(text).font(.subheadline).foregroundStyle(muted)
        }
        .padding(.vertical, 2)
        .listRowBackground(surface)
    }

    private func soundLegendRow(color: Color, label: String, detail: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                Circle().fill(color).frame(width: 9, height: 9)
                Text(label).font(.subheadline.weight(.semibold))
            }
            Text(detail).font(.caption).foregroundStyle(muted)
        }
        .padding(.vertical, 2)
        .listRowBackground(surface)
    }

    private func bulletListRow(symbol: String, tint: Color, title: String, items: [String]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Image(systemName: symbol).font(.subheadline.weight(.semibold)).foregroundStyle(tint)
                Text(title).font(.headline)
            }
            VStack(alignment: .leading, spacing: 6) {
                ForEach(items, id: \.self) { item in
                    HStack(alignment: .top, spacing: 8) {
                        Circle()
                            .fill(tint.opacity(0.8))
                            .frame(width: 5, height: 5)
                            .padding(.top, 7)
                        Text(item).font(.subheadline).foregroundStyle(muted)
                    }
                }
            }
        }
        .padding(.vertical, 2)
        .listRowBackground(surface)
    }

    private func explanation(_ title: String, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.headline)
            Text(text).foregroundStyle(muted)
        }.listRowBackground(surface)
    }

    private func bundleValue(_ key: String) -> String { Bundle.main.object(forInfoDictionaryKey: key) as? String ?? "—" }
}

private struct ExportFile: Identifiable {
    let url: URL
    var id: URL { url }
}

private struct ExportPicker: UIViewControllerRepresentable {
    let file: ExportFile
    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        UIDocumentPickerViewController(forExporting: [file.url], asCopy: true)
    }
    func updateUIViewController(_ controller: UIDocumentPickerViewController, context: Context) {}
    func makeCoordinator() -> URL { file.url.deletingLastPathComponent() }
    static func dismantleUIViewController(_ controller: UIDocumentPickerViewController, coordinator: URL) {
        try? FileManager.default.removeItem(at: coordinator)
    }
}
