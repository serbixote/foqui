import ActivityKit
import Flutter
import Foundation
import UIKit
import UserNotifications

/// Starts, updates, and ends the focus Live Activity. The session rules stay
/// in Dart. This only mirrors the cue it is given.
final class FocusLiveActivityPlugin: NSObject, FlutterPlugin {
  static let channelName = "foqui/session_signals"

  static func register(with registrar: FlutterPluginRegistrar) {
    let channel = FlutterMethodChannel(
      name: channelName,
      binaryMessenger: registrar.messenger()
    )
    let instance = FocusLiveActivityPlugin()
    registrar.addMethodCallDelegate(instance, channel: channel)
  }

  func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
    switch call.method {
    case "notificationPermission":
      notificationPermission(result)
    case "markNotificationPrompted":
      result(nil)
    case "openAppSettings":
      openAppSettings(result)
    case "sync":
      sync(call, result)
    default:
      result(FlutterMethodNotImplemented)
    }
  }

  /// Settings page for this app, where its permissions are listed.
  private func openAppSettings(_ result: @escaping FlutterResult) {
    guard let url = URL(string: UIApplication.openSettingsURLString) else {
      result(false)
      return
    }
    DispatchQueue.main.async {
      UIApplication.shared.open(url, options: [:]) { opened in
        result(opened)
      }
    }
  }

  /// Alert permission, not a provisional grant. A quiet grant still needs a
  /// real yes before a session can start.
  private func notificationPermission(_ result: @escaping FlutterResult) {
    UNUserNotificationCenter.current().getNotificationSettings { settings in
      let status = Self.describe(settings)
      DispatchQueue.main.async {
        result(status)
      }
    }
  }

  private static func describe(_ settings: UNNotificationSettings) -> String {
    switch settings.authorizationStatus {
    case .authorized, .ephemeral:
      return settings.alertSetting == .enabled ? "granted" : "denied"
    case .denied:
      return "denied"
    case .notDetermined, .provisional:
      return "notDetermined"
    @unknown default:
      return "unknown"
    }
  }

  private func sync(_ call: FlutterMethodCall, _ result: @escaping FlutterResult) {
    guard let args = call.arguments as? [String: Any] else {
      result(FlutterError(code: "BAD_ARGS", message: "Missing session signal.", details: nil))
      return
    }
    guard #available(iOS 16.1, *) else {
      result(nil)
      return
    }
    Task { @MainActor in
      await FocusLiveActivityController.shared.sync(args)
      result(nil)
    }
  }
}

@available(iOS 16.1, *)
@MainActor
final class FocusLiveActivityController {
  static let shared = FocusLiveActivityController()

  func sync(_ args: [String: Any]) async {
    let kind = args["kind"] as? String ?? "closed"
    if kind == "closed" {
      await close(args)
      return
    }
    await present(args, kind: kind)
  }

  private func present(_ args: [String: Any], kind: String) async {
    let endsAt = date(args, key: "endsAt")
    let attributes = FocusSessionAttributes(
      title: string(args, key: "title"),
      emoji: string(args, key: "emoji"),
      finishedTitle: string(args, key: "finishedTitle"),
      finishedBody: string(args, key: "finishedBody"),
      focusingTitle: string(args, key: "focusingTitle"),
      blockingTitle: string(args, key: "blockingTitle")
    )
    let state = FocusSessionAttributes.ContentState(
      startedAt: date(args, key: "startedAt"),
      endsAt: endsAt,
      paused: kind == "paused",
      finished: false,
      detail: string(args, key: "detail"),
      blockListName: string(args, key: "blockListName"),
      progress: number(args, key: "progress"),
      status: string(args, key: "status"),
      pauseStartedAt: date(args, key: "pauseStartedAt"),
      pauseEndsAt: date(args, key: "pauseEndsAt")
    )
    await endAll(immediate: true, state: nil)
    if #available(iOS 16.2, *) {
      let stale = kind == "running" ? endsAt : nil
      let content = ActivityContent(state: state, staleDate: stale)
      _ = try? Activity.request(attributes: attributes, content: content, pushType: nil)
    } else {
      _ = try? Activity.request(attributes: attributes, contentState: state, pushType: nil)
    }
  }

  private func close(_ args: [String: Any]) async {
    let finished = args["finished"] as? Bool ?? false
    let keepAlert = args["keepAlert"] as? Bool ?? true
    // The completion alert is the announcement. A finished card does not stay
    // on the Lock Screen, and neither does one the person ended early.
    let immediate = finished || !keepAlert
    await endAll(immediate: immediate, state: nil)
  }

  private func endAll(
    immediate: Bool,
    state: FocusSessionAttributes.ContentState?
  ) async {
    let policy: ActivityUIDismissalPolicy = immediate ? .immediate : .default
    for activity in Activity<FocusSessionAttributes>.activities {
      if #available(iOS 16.2, *) {
        let content = state.map { ActivityContent(state: $0, staleDate: nil) }
        await activity.end(content, dismissalPolicy: policy)
      } else {
        await activity.end(using: state, dismissalPolicy: policy)
      }
    }
  }

  private func string(_ args: [String: Any], key: String) -> String {
    args[key] as? String ?? ""
  }

  private func number(_ args: [String: Any], key: String) -> Double {
    (args[key] as? NSNumber)?.doubleValue ?? 0
  }

  private func date(_ args: [String: Any], key: String) -> Date? {
    guard let millis = args[key] as? NSNumber else { return nil }
    let value = millis.doubleValue
    if value <= 0 { return nil }
    return Date(timeIntervalSince1970: value / 1000)
  }
}
