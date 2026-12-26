// WidgetKit extension rendering the Lock Screen and Dynamic Island Live Activity for Sleep Tracker.

import ActivityKit
import SwiftUI
import WidgetKit

@main
struct SleepTrackerWidgets: WidgetBundle {
    var body: some Widget {
        SleepTrackerLiveActivity()
    }
}

private let liveAccent = Color(red: 0.77, green: 0.80, blue: 1.0)
private let liveBgTop = Color(red: 0.11, green: 0.08, blue: 0.27)
private let liveBgBottom = Color(red: 0.22, green: 0.12, blue: 0.44)

struct SleepTrackerLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: SleepActivityAttributes.self) { context in
            LockScreenSleepCard(state: context.state)
                .activityBackgroundTint(Color.clear)
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    ZStack {
                        Circle()
                            .fill(Color(red: 0.28, green: 0.36, blue: 0.92))
                            .frame(width: 24, height: 24)
                        Image(systemName: "moon.fill")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                    .padding(.leading, 8)
                    .padding(.top, 4)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    if let alarmDate = context.state.alarmDate {
                        HStack(spacing: 4) {
                            Image(systemName: "alarm")
                                .font(.caption.weight(.medium))
                            Text(alarmDate, style: .time)
                                .font(.subheadline.weight(.medium).monospacedDigit())
                        }
                        .foregroundStyle(.white.opacity(0.9))
                        .padding(.trailing, 8)
                        .padding(.top, 6)
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("SLEEP TRACKER")
                            .font(.caption.weight(.semibold))
                            .tracking(0.8)
                            .foregroundStyle(.white.opacity(0.75))
                        elapsedLabel(state: context.state, fontSize: 28)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 8)
                    .padding(.bottom, 4)
                }
            } compactLeading: {
                Image(systemName: "moon.fill")
                    .font(.caption)
                    .foregroundStyle(liveAccent)
            } compactTrailing: {
                if context.state.isPaused {
                    Text("Paused")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.85))
                } else {
                    Text(context.state.timerOrigin, style: .timer)
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.trailing)
                        .frame(maxWidth: 54)
                }
            } minimal: {
                Image(systemName: "moon.fill")
                    .font(.caption2)
                    .foregroundStyle(liveAccent)
            }
            .keylineTint(liveAccent)
        }
    }
}

private struct LockScreenSleepCard: View {
    let state: SleepActivityAttributes.ContentState

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .center) {
                HStack(spacing: 7) {
                    ZStack {
                        Circle()
                            .fill(Color(red: 0.28, green: 0.36, blue: 0.92))
                            .frame(width: 20, height: 20)
                        Image(systemName: "moon.fill")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                    Text("SLEEP TRACKER")
                        .font(.caption.weight(.semibold))
                        .tracking(0.8)
                        .foregroundStyle(.white.opacity(0.88))
                }
                Spacer(minLength: 8)
                if let alarmDate = state.alarmDate {
                    HStack(spacing: 5) {
                        Image(systemName: "alarm")
                            .font(.caption.weight(.medium))
                        Text(alarmDate, style: .time)
                            .font(.subheadline.weight(.medium).monospacedDigit())
                    }
                    .foregroundStyle(.white.opacity(0.9))
                }
            }

            elapsedLabel(state: state, fontSize: 34)
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            LinearGradient(
                colors: [liveBgTop, liveBgBottom],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        )
    }
}

@ViewBuilder
private func elapsedLabel(state: SleepActivityAttributes.ContentState, fontSize: CGFloat) -> some View {
    if state.isPaused {
        VStack(alignment: .leading, spacing: 2) {
            Text("\(Text(formatPaused(state.pausedElapsed)).font(.system(size: fontSize, weight: .bold, design: .rounded)).monospacedDigit().foregroundColor(.white)) \(Text("paused").font(.subheadline.weight(.medium)).foregroundColor(.white.opacity(0.68)))")
                .lineLimit(1)
            Text("Tap to resume")
                .font(.caption.weight(.medium))
                .foregroundStyle(liveAccent.opacity(0.9))
                .lineLimit(1)
        }
    } else {
        Text("\(Text(state.timerOrigin, style: .timer).font(.system(size: fontSize, weight: .bold, design: .rounded)).monospacedDigit().foregroundColor(.white)) \(Text("in bed").font(.subheadline.weight(.medium)).foregroundColor(.white.opacity(0.68)))")
            .lineLimit(1)
    }
}

private func formatPaused(_ interval: TimeInterval) -> String {
    let totalMinutes = max(0, Int(interval) / 60)
    let hours = totalMinutes / 60
    let minutes = totalMinutes % 60
    return String(format: "%02dh %02dm", hours, minutes)
}
