import ActivityKit
import Foundation

/// Shared by the app and the widget extension. The two copies have to match.
@available(iOS 16.1, *)
struct FocusSessionAttributes: ActivityAttributes {
  struct ContentState: Codable, Hashable {
    var startedAt: Date?
    var endsAt: Date?
    var paused: Bool
    var finished: Bool
    var detail: String
    var blockListName: String
    var progress: Double
    var status: String
    var pauseStartedAt: Date?
    var pauseEndsAt: Date?
  }

  var title: String
  var emoji: String
  var finishedTitle: String
  var finishedBody: String
  var focusingTitle: String
  var blockingTitle: String
}
