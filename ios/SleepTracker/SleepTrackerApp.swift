// App entry point and SwiftUI screens for recording and reviewing sessions.
// The app shares one SessionModel across the Track, History, and Trends tabs.

import AVFoundation
import SwiftUI

@main
struct SleepTrackerApp: App {
    @StateObject private var model = SessionModel()

    var body: some Scene {
        WindowGroup {
            SleepTrackerView()
                .environmentObject(model)
                .preferredColorScheme(.dark)
        }
    }
}

let nightBackground = Color(red: 0.035, green: 0.043, blue: 0.075)
let surface = Color(red: 0.12, green: 0.15, blue: 0.25).opacity(0.48)
let accent = Color(red: 0.77, green: 0.80, blue: 1.0)
let muted = Color(red: 0.66, green: 0.70, blue: 0.80)

struct AmbientBackground: View {
    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height
            ZStack {
                nightBackground
                glow(color: Color(red: 0.12, green: 0.30, blue: 0.52), opacity: 0.48,
                     center: CGPoint(x: w * 0.18, y: h * 0.10), radius: w * 0.95)
                glow(color: Color(red: 0.30, green: 0.16, blue: 0.54), opacity: 0.44,
                     center: CGPoint(x: w * 0.88, y: h * 0.16), radius: w * 0.92)
                glow(color: Color(red: 0.13, green: 0.20, blue: 0.44), opacity: 0.30,
                     center: CGPoint(x: w * 0.48, y: h * 0.44), radius: w * 0.88)
                glow(color: Color(red: 0.20, green: 0.13, blue: 0.40), opacity: 0.26,
                     center: CGPoint(x: w * 0.18, y: h * 0.82), radius: w * 0.85)
            }
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
    }

    private func glow(color: Color, opacity: Double, center: CGPoint, radius: CGFloat) -> some View {
        Circle()
            .fill(RadialGradient(
                stops: [
                    .init(color: color.opacity(opacity), location: 0.0),
                    .init(color: color.opacity(opacity * 0.68), location: 0.32),
                    .init(color: color.opacity(opacity * 0.30), location: 0.65),
                    .init(color: color.opacity(opacity * 0.08), location: 0.85),
                    .init(color: color.opacity(0), location: 1.0)
                ],
                center: .center, startRadius: 0, endRadius: radius
            ))
            .frame(width: radius * 2, height: radius * 2)
            .position(center)
    }
}

extension View {
    func glassCard(cornerRadius: CGFloat = 16) -> some View {
        self
            .background(.ultraThinMaterial.opacity(0.16), in: RoundedRectangle(cornerRadius: cornerRadius))
            .background(surface, in: RoundedRectangle(cornerRadius: cornerRadius))
            .overlay(RoundedRectangle(cornerRadius: cornerRadius).strokeBorder(accent.opacity(0.06), lineWidth: 0.5))
    }
}

struct SleepTrackerView: View {
    @EnvironmentObject private var model: SessionModel
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL
    @State private var tab = 0
    @State private var selectedNight: Night?

    var body: some View {
        TabView(selection: $tab) {
            track
                .tabItem { Label("Track", systemImage: "moon.stars") }
                .tag(0)
            HistoryView { selectedNight = $0 }
                .tabItem { Label("History", systemImage: "clock") }
                .tag(1)
            TrendsView(sessions: model.historyNights) { selectedNight = $0 }
                .tabItem { Label("Trends", systemImage: "chart.bar") }
                .tag(2)
            SettingsView()
                .tabItem { Label("Settings", systemImage: "gearshape") }
                .tag(3)
        }
        .tint(accent)
        .sheet(item: $selectedNight, onDismiss: model.stopPlayback) { night in
            NightDetail(originalNight: night)
        }
        .alert("Microphone access", isPresented: $model.showMicrophoneSettings) {
            Button("Open Settings") {
                if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Allow microphone access in Settings to detect nighttime sounds.")
        }
        .alert("Sleep Tracker", isPresented: Binding(
            get: { model.problem != nil },
            set: { if !$0 { model.problem = nil } }
        )) {
            Button("OK") { model.problem = nil }
        } message: {
            Text(model.problem ?? "")
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            // Recording can continue while locked. Analysis needs the app open.
            if phase != .active { model.pauseAnalysis() }
            else { Task { await model.becameActive() } }
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { note in
            Task { await model.handleInterruption(note) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .AVAudioEngineConfigurationChange)) { note in
            Task { await model.handleEngineChange(note) }
        }
    }

    private var track: some View {
        TrackView { night in
            tab = 1
            selectedNight = night
            if scenePhase == .active { model.analyze(night.id) }
        }
    }
}

private struct HistoryView: View {
    @EnvironmentObject private var model: SessionModel
    @State private var selecting = false
    @State private var selection = Set<UUID>()
    @State private var confirmDelete = false
    let openSession: (Night) -> Void

    var body: some View {
        let nights = model.historyNights
        NavigationStack {
            ScrollView {
                if nights.isEmpty {
                    ContentUnavailableView(
                        "No sessions yet", systemImage: "moon.zzz",
                        description: Text("Your sessions and saved clips will appear here.")
                    )
                    .containerRelativeFrame(.vertical)
                } else {
                    LazyVStack(spacing: 18) {
                        ForEach(nights) { night in
                            Button {
                                if selecting {
                                    if !selection.insert(night.id).inserted { selection.remove(night.id) }
                                } else {
                                    openSession(night)
                                }
                            } label: {
                                NightRow(night: night, title: night.startedAt.formatted(.dateTime.weekday(.wide).month(.abbreviated).day()),
                                         showsTimeRange: true, selected: selecting ? selection.contains(night.id) : nil)
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(selection.contains(night.id) ? .isSelected : [])
                            .disabled(selecting && (model.managingAudio || model.analyzingID == night.id))
                        }
                    }
                    .frame(maxWidth: 460)
                    .padding(24)
                    .frame(maxWidth: .infinity)
                }
            }
            .scrollBounceBehavior(.always, axes: .vertical)
            .background(AmbientBackground())
            .navigationTitle("History")
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                #if DEBUG
                if !selecting {
                    ToolbarItem(placement: .topBarLeading) {
                        Menu {
                            if model.sampleNights.isEmpty {
                                Button("Add 60 Days of Sample Data") { model.addSampleData() }
                            } else {
                                Button("Clear Sample Data") { model.clearSampleData() }
                            }
                        } label: {
                            Label("Sample data", systemImage: "wrench.and.screwdriver")
                        }
                    }
                }
                #endif
                if selecting {
                    ToolbarItem(placement: .topBarLeading) {
                        let eligible = Set(nights.map(\.id).filter { $0 != model.analyzingID })
                        let allSelected = !eligible.isEmpty && eligible.isSubset(of: selection)
                        Button(allSelected ? "Deselect All" : "Select All") {
                            selection = allSelected ? [] : eligible
                        }
                        .disabled(eligible.isEmpty || model.managingAudio)
                    }
                }
                if !nights.isEmpty {
                    ToolbarItem(placement: .topBarTrailing) {
                        if selecting {
                            Button("Cancel selection", systemImage: "xmark") { endSelection() }
                                .labelStyle(.iconOnly)
                        } else {
                            Button("Select") { selecting = true }
                        }
                    }
                }
            }
            .safeAreaInset(edge: .bottom) {
                if selecting && !selection.isEmpty {
                    Group {
                        if #available(iOS 26.0, *) {
                            Button { confirmDelete = true } label: {
                                Label(deleteTitle, systemImage: "trash")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.red)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                            }
                            .buttonStyle(.glass)
                        } else {
                            Button { confirmDelete = true } label: {
                                Label(deleteTitle, systemImage: "trash")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.red)
                                    .padding(.horizontal, 20)
                                    .padding(.vertical, 12)
                                    .background(.ultraThinMaterial, in: Capsule())
                                    .overlay(Capsule().strokeBorder(Color.white.opacity(0.16), lineWidth: 0.7))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .disabled(model.managingAudio)
                    .padding(8)
                    .frame(maxWidth: .infinity)
                    .confirmationDialog("Delete the selected sessions and their recordings?", isPresented: $confirmDelete, titleVisibility: .visible) {
                        Button(deleteTitle, role: .destructive) {
                            for night in nights where selection.contains(night.id) { model.delete(night) }
                            selection.formIntersection(model.historyNights.map(\.id))
                            if selection.isEmpty { endSelection() }
                        }
                    }
                }
            }
            .onChange(of: nights.map(\.id)) { _, ids in
                selection.formIntersection(ids)
                if ids.isEmpty { endSelection() }
            }
            .onChange(of: model.analyzingID) { _, id in
                if let id { selection.remove(id) }
            }
        }
        .toolbarBackground(nightBackground, for: .tabBar)
        .toolbarBackground(.visible, for: .tabBar)
    }

    private var deleteTitle: String {
        switch selection.count {
        case 0: "Delete selected sessions"
        case 1: "Delete 1 session"
        default: "Delete \(selection.count) sessions"
        }
    }

    private func endSelection() {
        selecting = false
        selection.removeAll()
    }
}

struct NightRow: View {
    @EnvironmentObject private var model: SessionModel
    let night: Night
    let title: String
    var showsTimeRange = false
    var selected: Bool?

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: night.wasInterrupted ? "exclamationmark.circle" : "moon")
                .foregroundStyle(accent)
                .frame(width: 42, height: 42)
                .background(accent.opacity(0.10), in: RoundedRectangle(cornerRadius: 12))
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline)
                if showsTimeRange {
                    Text(night.timeRange).font(.subheadline.monospacedDigit()).foregroundStyle(muted)
                }
                if model.isSampleNight(night.id) {
                    Text("Sample session").font(.caption).foregroundStyle(muted)
                }
                HStack(spacing: 4) {
                    SleepDurationValue(seconds: night.duration)
                    Text("·").foregroundStyle(muted)
                    SoundCountValue(night: night, showUnit: true)
                }
                .font(.subheadline)
                .accessibilityElement(children: .combine)
            }
            Spacer()
            if let selected {
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .font(.title3).foregroundStyle(selected ? accent : muted)
                    .accessibilityHidden(true)
            } else {
                Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(muted)
            }
        }
        .padding(14)
        .glassCard(cornerRadius: 19)
        .contentShape(Rectangle())
    }
}

struct SoundCountValue: View {
    let night: Night
    var showUnit = false

    var body: some View {
        let count = night.episodes.count
        let unit = count == 1 ? "episode" : "episodes"
        Text(showUnit ? "\(count) \(unit)" : String(count))
            .bold()
            .monospacedDigit()
            .foregroundStyle(night.needsAnalysis ? muted : Self.color(for: Double(count)))
            .accessibilityLabel(night.needsAnalysis ? "\(count) \(unit) so far, analysis pending" : "\(count) \(unit)")
    }

    static func color(for count: Double) -> Color {
        switch count {
        case 0: .green
        case 0...5: .yellow
        default: .red
        }
    }
}

private struct NightDetail: View {
    let originalNight: Night
    @EnvironmentObject private var model: SessionModel
    @Environment(\.dismiss) private var dismiss
    @State private var confirmDelete = false
    @State private var editingCheckIn = false
    @State private var showingInterruptions = false

    private var night: Night {
        model.historyNights.first(where: { $0.id == originalNight.id }) ?? originalNight
    }

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        sessionSummary

                        if model.analyzingID == night.id {
                            ProgressView(value: model.analysisProgress) {
                                Text("Analyzing recording… Keep Sleep Tracker open.")
                            } currentValueLabel: {
                                Text(model.analysisProgress, format: .percent.precision(.fractionLength(0)))
                                    .monospacedDigit()
                            }
                            .tint(accent)
                        } else if night.needsAnalysis {
                            Text("\(night.analysisProgress, format: .percent.precision(.fractionLength(0))) analyzed")
                                .font(.subheadline.monospacedDigit())
                                .foregroundStyle(muted)
                            Button("Analyze remaining audio") { model.analyze(night.id) }
                                .buttonStyle(.bordered)
                                .disabled(model.startedAt != nil || model.isBusy || model.managingAudio || model.analyzingID != nil)
                        }

                        if let problem = model.analysisProblems[night.id] {
                            Text(problem).font(.footnote).foregroundStyle(muted)
                        }

                        SessionSoundsView(night: night) {
                            withAnimation { proxy.scrollTo(SessionSoundsView.graphAnchor, anchor: .center) }
                        }
                        if !model.isSampleNight(night.id), model.startedAt != nil, !night.activeClips.isEmpty {
                            Text("Episode audio is available after the current session ends.")
                                .font(.footnote)
                                .foregroundStyle(muted)
                        }
                    }
                    .padding(24)
                    .frame(maxWidth: 520)
                    .frame(maxWidth: .infinity, alignment: .top)
                }
            }
            .background(AmbientBackground())
            .navigationTitle("Session")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close session", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly).tint(accent)
                }
                ToolbarItem(placement: .primaryAction) {
                    Button(role: .destructive) { confirmDelete = true } label: {
                        Label("Delete session", systemImage: "trash")
                    }
                    .disabled(model.analyzingID == night.id || model.managingAudio)
                    .tint(.red)
                }
            }
            .sheet(isPresented: $editingCheckIn) {
                NightCheckInEditor(initial: night.checkIn ?? NightCheckIn()) { checkIn in
                    model.editNight(night.id) { $0.checkIn = checkIn }
                }
            }
            .sheet(isPresented: $showingInterruptions) {
                InterruptionReport(gaps: night.gaps ?? [])
            }
            .confirmationDialog("Delete this session and its clips?", isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Delete session", role: .destructive) {
                    model.delete(night)
                    if !model.historyNights.contains(where: { $0.id == night.id }) { dismiss() }
                }
            }
        }
    }

    private var sessionSummary: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Summary").font(.headline)
            HStack(spacing: 6) {
                HStack(spacing: 4) {
                    Image(systemName: "calendar")
                    Text(compactDates(start: night.startedAt, end: night.endedAt))
                }
                Spacer(minLength: 8)
                HStack(spacing: 4) {
                    Image(systemName: "clock")
                    Text(night.timeRange)
                        .monospacedDigit()
                }
            }
            .font(.subheadline)
            .foregroundStyle(muted)
            .lineLimit(1)
            .minimumScaleFactor(0.75)

            ViewThatFits(in: .horizontal) {
                HStack(alignment: .top, spacing: 12) { summaryMetrics }
                VStack(alignment: .center, spacing: 8) { summaryMetrics }
            }
            .padding(.vertical, 8)

            if let checkIn = night.checkIn {
                if !checkIn.tags.isEmpty {
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: "tag")
                            .font(.subheadline)
                            .foregroundStyle(muted)
                        Text(NightTag.allCases.filter { checkIn.tags.contains($0) }.map(\.rawValue).joined(separator: " · "))
                            .font(.subheadline)
                            .foregroundStyle(muted)
                    }
                }
                if !checkIn.notes.isEmpty {
                    let longNote = checkIn.notes.count > 120 || checkIn.notes.filter(\.isNewline).count >= 3
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: "note.text")
                            .font(.subheadline)
                            .foregroundStyle(muted)
                            .padding(.top, 2)
                        if longNote {
                            ScrollView {
                                Text(checkIn.notes)
                                    .font(.subheadline)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                            .frame(height: 76)
                        } else {
                            Text(checkIn.notes)
                                .font(.subheadline)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                }
            }
            if model.isSampleNight(night.id) {
                Label("Sample session · Audio unavailable", systemImage: "waveform.slash")
                    .font(.footnote).foregroundStyle(muted)
            }
            if let gaps = night.gaps, !gaps.isEmpty {
                Button {
                    showingInterruptions = true
                } label: {
                    HStack(spacing: 6) {
                        Text("\(gaps.count) \(gaps.count == 1 ? "interruption" : "interruptions")")
                        Image(systemName: "info.circle")
                    }
                    .font(.subheadline)
                    .padding(.vertical, 6)
                }
                .accessibilityHint("Shows the timing and reason for each interruption")
            }
            if night.wasInterrupted {
                Label("Listening ended early. This session may be incomplete.", systemImage: "exclamationmark.circle")
                    .font(.footnote).foregroundStyle(muted)
            }
        }
        .padding(14)
        .glassCard(cornerRadius: 16)
    }

    @ViewBuilder private var summaryMetrics: some View {
        summaryMetric("Duration") { SleepDurationValue(seconds: night.duration) }
        summaryMetric("Episodes") { SoundCountValue(night: night) }
        sleepRatingMetric
    }

    private var sleepRatingMetric: some View {
        Button { editingCheckIn = true } label: {
            VStack(alignment: .center, spacing: 4) {
                if let rating = night.checkIn?.restedRating {
                    RestedScore(value: Double(rating), showScale: false)
                        .font(.system(.title2, design: .rounded).weight(.semibold))
                } else {
                    Text("Add")
                        .font(.system(.title2, design: .rounded).weight(.semibold))
                        .foregroundStyle(accent)
                }
                Text("Rating")
                    .font(.subheadline)
                    .foregroundStyle(accent)
                    .overlay(alignment: .trailing) {
                        Image(systemName: "pencil")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(accent)
                            .offset(x: 14)
                    }
            }
            .padding(.vertical, 12)
            .padding(.horizontal, 8)
            .frame(maxWidth: .infinity, alignment: .center)
            .background(Color(red: 0.05, green: 0.06, blue: 0.11).opacity(0.42), in: RoundedRectangle(cornerRadius: 14))
            .contentShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .disabled(model.analyzingID == night.id)
        .accessibilityLabel(night.checkIn?.restedRating.map { "Edit sleep rating, \($0) out of 5" } ?? "Add sleep rating")
    }

    private func compactDates(start: Date, end: Date) -> String {
        let cal = Calendar.current
        let sameDay = cal.isDate(start, inSameDayAs: end)
        let sameYear = cal.component(.year, from: start) == cal.component(.year, from: end)
        let dayFormat = Date.FormatStyle().weekday(.abbreviated).month(.abbreviated).day()
        let fullDayFormat = dayFormat.year()
        if sameDay {
            return start.formatted(fullDayFormat)
        }
        if sameYear {
            let year = cal.component(.year, from: end)
            return "\(start.formatted(dayFormat)) – \(end.formatted(dayFormat)), \(year)"
        }
        return "\(start.formatted(fullDayFormat)) – \(end.formatted(fullDayFormat))"
    }

    private func summaryMetric<Value: View>(_ title: String, @ViewBuilder value: () -> Value) -> some View {
        VStack(alignment: .center, spacing: 4) {
            value().font(.system(.title2, design: .rounded).weight(.semibold))
            Text(title).font(.subheadline).foregroundStyle(muted)
        }
        .lineLimit(1)
        .minimumScaleFactor(0.75)
        .padding(.vertical, 12)
        .padding(.horizontal, 8)
        .frame(maxWidth: .infinity, alignment: .center)
        .background(Color(red: 0.05, green: 0.06, blue: 0.11).opacity(0.42), in: RoundedRectangle(cornerRadius: 14))
        .accessibilityElement(children: .combine)
    }
}

private struct InterruptionReport: View {
    let gaps: [RecordingGap]
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(gaps.indices, id: \.self) { index in
                let gap = gaps[index]
                VStack(alignment: .leading, spacing: 6) {
                    Text(gap.reason).font(.headline)
                    if let end = gap.end {
                        Text(gap.start.formatted(.dateTime.month().day().hour().minute().second())
                             + " – " + end.formatted(.dateTime.month().day().hour().minute().second()))
                        let duration = Duration.seconds(max(0, end.timeIntervalSince(gap.start)).rounded())
                        Text("Duration · \(duration.formatted(.units(allowed: [.hours, .minutes, .seconds], width: .abbreviated)))")
                            .foregroundStyle(muted)
                    } else {
                        Text(gap.start.formatted(.dateTime.month().day().hour().minute().second()))
                        Text("End time and duration unavailable").foregroundStyle(muted)
                    }
                }
                .font(.subheadline.monospacedDigit())
                .listRowBackground(surface)
            }
            .scrollContentBackground(.hidden)
            .background(AmbientBackground())
            .navigationTitle("Interruptions")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close interruptions", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly)
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct NightCheckInEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var draft: NightCheckIn
    let save: (NightCheckIn?) -> Bool

    init(initial: NightCheckIn, save: @escaping (NightCheckIn?) -> Bool) {
        _draft = State(initialValue: initial)
        self.save = save
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    editorCard("How rested do you feel?") {
                        VStack(alignment: .leading, spacing: 10) {
                            Picker("Rested rating", selection: $draft.restedRating) {
                                Text("Skip").tag(nil as Int?)
                                ForEach(1...5, id: \.self) { rating in
                                    Text(String(rating)).tag(Optional(rating))
                                }
                            }
                            .pickerStyle(.segmented)
                            Text("1 · Not rested     5 · Very rested")
                                .font(.footnote)
                                .foregroundStyle(muted)
                        }
                    }
                    editorCard("Notes") {
                        ZStack(alignment: .topLeading) {
                            if draft.notes.isEmpty {
                                Text("Add a note")
                                    .foregroundStyle(muted.opacity(0.6))
                                    .padding(.top, 8)
                                    .allowsHitTesting(false)
                            }
                            FixedNotesEditor(text: $draft.notes)
                                .frame(height: 84)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    editorCard("Tags") {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 120), spacing: 8)], spacing: 8) {
                            ForEach(NightTag.allCases) { tag in
                                let selected = draft.tags.contains(tag)
                                SelectionChip(title: tag.rawValue, selected: selected) {
                                    if selected { draft.tags.remove(tag) }
                                    else { draft.tags.insert(tag) }
                                }
                            }
                        }
                    }
                }
                .padding(20)
                .frame(maxWidth: 520)
                .frame(maxWidth: .infinity, alignment: .top)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(AmbientBackground())
            .navigationTitle("Sleep rating")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", systemImage: "checkmark") {
                        draft.notes = draft.notes.trimmingCharacters(in: .whitespacesAndNewlines)
                        let empty = draft.restedRating == nil && draft.notes.isEmpty && draft.tags.isEmpty
                        if save(empty ? nil : draft) { dismiss() }
                    }
                    .labelStyle(.iconOnly)
                }
            }
        }
        .tint(accent)
    }

    private func editorCard<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(muted)
                .textCase(.uppercase)
                .padding(.leading, 4)
            content()
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .glassCard(cornerRadius: 16)
        }
    }
}

private struct FixedNotesEditor: UIViewRepresentable {
    @Binding var text: String

    func makeCoordinator() -> Coordinator { Coordinator(text: $text) }

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.delegate = context.coordinator
        view.isScrollEnabled = true
        view.alwaysBounceVertical = true
        view.showsVerticalScrollIndicator = true
        view.backgroundColor = .clear
        view.font = .preferredFont(forTextStyle: .body)
        view.textColor = .label
        view.textContainerInset = UIEdgeInsets(top: 8, left: 0, bottom: 8, right: 0)
        view.textContainer.lineFragmentPadding = 0
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        view.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        return view
    }

    func updateUIView(_ uiView: UITextView, context: Context) {
        if uiView.text != text { uiView.text = text }
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        @Binding var text: String
        init(text: Binding<String>) { _text = text }
        func textViewDidChange(_ textView: UITextView) { text = textView.text }
    }
}

let playbackColor = Color(red: 0.37, green: 0.89, blue: 0.80)

struct WaveformSlider: View {
    let peaks: [Float]
    let progress: Double
    let positionLabel: String
    let seek: (Double) -> Void

    var body: some View {
        Canvas { context, size in
            if peaks.isEmpty {
                let track = CGRect(x: 0, y: size.height / 2 - 1, width: size.width, height: 2)
                context.fill(Path(track), with: .color(accent.opacity(0.45)))
            }
            let step = size.width / CGFloat(max(1, peaks.count))
            for (index, peak) in peaks.enumerated() {
                let x = (CGFloat(index) + 0.5) * step
                let height = max(2, CGFloat(peak) * (size.height - 4))
                let bar = CGRect(x: x - step * 0.3, y: (size.height - height) / 2,
                                 width: step * 0.6, height: height)
                let color = x <= progress * size.width ? playbackColor : accent.opacity(0.45)
                context.fill(Path(roundedRect: bar, cornerRadius: 1), with: .color(color))
            }
            let x = progress * size.width
            let playhead = CGRect(x: min(x, max(0, size.width - 2)), y: 0,
                                  width: 2, height: size.height)
            context.fill(Path(playhead), with: .color(playbackColor))
        }
        .overlay { WaveformTouchArea(seek: seek) }
        .frame(height: 44)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Playback position")
        .accessibilityValue(positionLabel)
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: seek(min(1, progress + 0.1))
            case .decrement: seek(max(0, progress - 0.1))
            @unknown default: break
            }
        }
    }
}

struct EpisodeLabelEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<NightSound>
    let save: ([NightSound]) -> Bool

    init(labels: [NightSound], save: @escaping ([NightSound]) -> Bool) {
        _selected = State(initialValue: Set(labels))
        self.save = save
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 120), spacing: 8)], spacing: 8) {
                        ForEach(NightSound.allCases, id: \.self) { sound in
                            SelectionChip(title: sound.title, selected: selected.contains(sound)) {
                                if selected.contains(sound) { selected.remove(sound) }
                                else { selected.insert(sound) }
                            }
                        }
                    }
                    .padding(.vertical, 4)
                } footer: {
                    if selected.isEmpty { Text("Select at least one label.") }
                }
                .listRowBackground(surface)
            }
            .scrollContentBackground(.hidden)
            .background(AmbientBackground())
            .navigationTitle("Edit labels")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", systemImage: "checkmark") {
                        if save(NightSound.allCases.filter { selected.contains($0) }) { dismiss() }
                    }
                    .labelStyle(.iconOnly)
                    .disabled(selected.isEmpty)
                }
            }
        }
        .tint(accent)
    }
}

private struct SelectionChip: View {
    let title: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if selected { Image(systemName: "checkmark") }
                Text(title)
            }
            .font(.subheadline)
            .foregroundStyle(selected ? nightBackground : accent)
            .padding(.horizontal, 8)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(selected ? accent : nightBackground, in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct WaveformTouchArea: UIViewRepresentable {
    let seek: (Double) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(seek: seek) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        let coordinator = context.coordinator
        let pan = UIPanGestureRecognizer(target: coordinator, action: #selector(Coordinator.scrub(_:)))
        pan.maximumNumberOfTouches = 1
        pan.delegate = coordinator
        let tap = UITapGestureRecognizer(target: coordinator, action: #selector(Coordinator.scrub(_:)))
        tap.require(toFail: pan)
        view.addGestureRecognizer(pan)
        view.addGestureRecognizer(tap)
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        context.coordinator.seek = seek
        view.isUserInteractionEnabled = context.environment.isEnabled
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var seek: (Double) -> Void
        init(seek: @escaping (Double) -> Void) { self.seek = seek }

        func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
            guard let pan = gesture as? UIPanGestureRecognizer else { return true }
            let velocity = pan.velocity(in: pan.view)
            return abs(velocity.x) > abs(velocity.y)
        }

        // Let the page scroll as soon as the waveform rejects a vertical pan.
        func gestureRecognizer(_ gesture: UIGestureRecognizer,
                               shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            guard let scroll = other.view as? UIScrollView else { return false }
            return other === scroll.panGestureRecognizer
        }

        @objc func scrub(_ gesture: UIGestureRecognizer) {
            guard let view = gesture.view, view.bounds.width > 0,
                  [.began, .changed, .ended].contains(gesture.state) else { return }
            seek(min(1, max(0, gesture.location(in: view).x / view.bounds.width)))
        }
    }
}

func durationText(_ seconds: TimeInterval) -> String {
    let total = max(0, Int(seconds.rounded()))
    if total >= 3600 { return "\(total / 3600)h \((total % 3600) / 60)m" }
    if total >= 60 { return "\(total / 60)m \(total % 60)s" }
    return "\(total)s"
}
