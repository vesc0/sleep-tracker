// Shared Live Activity data model compiled into both SleepTracker and SleepTrackerWidgets.

import ActivityKit
import Foundation

struct SleepActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var timerOrigin: Date
        var isPaused: Bool
        var pausedElapsed: TimeInterval
        var alarmDate: Date?
    }

    let sessionID: UUID
    let startedAt: Date
}
