// Manages the Lock Screen and Dynamic Island Live Activity for an active sleep session.

import ActivityKit
import Foundation

@MainActor
enum SleepLiveActivity {
    static func start(sessionID: UUID, startedAt: Date, alarmDate: Date?) {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let attributes = SleepActivityAttributes(sessionID: sessionID, startedAt: startedAt)
        let state = SleepActivityAttributes.ContentState(
            timerOrigin: startedAt,
            isPaused: false,
            pausedElapsed: 0,
            alarmDate: activeAlarm(alarmDate)
        )
        Task {
            await endAll()
            let content = ActivityContent(state: state, staleDate: nil)
            _ = try? Activity.request(attributes: attributes, content: content, pushType: nil)
        }
    }

    static func update(startedAt: Date, isPaused: Bool, pausedElapsed: TimeInterval, alarmDate: Date?) {
        let state = SleepActivityAttributes.ContentState(
            timerOrigin: startedAt,
            isPaused: isPaused,
            pausedElapsed: pausedElapsed,
            alarmDate: activeAlarm(alarmDate)
        )
        let content = ActivityContent(state: state, staleDate: nil)
        Task {
            for activity in Activity<SleepActivityAttributes>.activities {
                await activity.update(content)
            }
        }
    }

    static func end() {
        Task { await endAll() }
    }

    private static func endAll() async {
        for activity in Activity<SleepActivityAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }

    private static func activeAlarm(_ date: Date?) -> Date? {
        guard let date, date > Date() else { return nil }
        return date
    }
}
