import ActivityKit
import SwiftUI
import WidgetKit

@main
struct FocusLiveActivityBundle: WidgetBundle {
  var body: some Widget {
    FocusSessionLiveActivity()
  }
}

/// Same charcoal, violet, and track as the in-app session sheet.
private enum FoquiActivity {
  static let violet = Color(red: 129 / 255, green: 84 / 255, blue: 232 / 255)
  static let surface = Color(red: 44 / 255, green: 44 / 255, blue: 46 / 255)
  static let track = Color(red: 74 / 255, green: 74 / 255, blue: 78 / 255)
  static let secondary = Color(red: 142 / 255, green: 142 / 255, blue: 147 / 255)
  static let label = Color.white
  static let live = Color(red: 48 / 255, green: 209 / 255, blue: 88 / 255)
  static let paused = Color(red: 1, green: 159 / 255, blue: 10 / 255)
}

struct FocusSessionLiveActivity: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: FocusSessionAttributes.self) { context in
      FocusLockScreen(context: context)
        .activityBackgroundTint(FoquiActivity.surface)
        .activitySystemActionForegroundColor(FoquiActivity.label)
    } dynamicIsland: { context in
      DynamicIsland {
        DynamicIslandExpandedRegion(.leading) {
          FoquiMark(size: 36)
        }
        DynamicIslandExpandedRegion(.center) {
          FocusTitle(context: context)
        }
        DynamicIslandExpandedRegion(.trailing) {
          FocusCountdown(context: context)
        }
        DynamicIslandExpandedRegion(.bottom) {
          VStack(alignment: .leading, spacing: 6) {
            FocusBlockingLine(context: context)
            if showsProgress(context) {
              FocusProgress(context: context)
            }
          }
        }
      } compactLeading: {
        FoquiMark(size: 22)
      } compactTrailing: {
        FocusCountdown(context: context)
      } minimal: {
        FoquiMark(size: 18)
      }
    }
  }
}

private struct FocusLockScreen: View {
  let context: ActivityViewContext<FocusSessionAttributes>

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack(alignment: .center, spacing: 12) {
        FoquiMark(size: 58)
        VStack(alignment: .leading, spacing: 4) {
          HStack(alignment: .center, spacing: 8) {
            FocusTitle(context: context, large: true)
            FocusCountdown(context: context, prominent: true)
          }
          FocusStatusLine(context: context)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
      }
      VStack(alignment: .leading, spacing: 6) {
        FocusBlockingLine(context: context)
        if showsProgress(context) {
          FocusProgress(context: context)
        }
      }
    }
    .padding(16)
  }
}

private struct FocusTitle: View {
  let context: ActivityViewContext<FocusSessionAttributes>
  var large = false

  var body: some View {
    HStack(spacing: large ? 6 : 4) {
      if !context.attributes.emoji.isEmpty {
        Text(context.attributes.emoji)
          .font(.system(size: large ? 22 : 15))
          .lineLimit(1)
      }
      Text(context.attributes.title)
        .font(.system(size: large ? 20 : 15, weight: .semibold))
        .foregroundStyle(FoquiActivity.label)
        .lineLimit(1)
        .minimumScaleFactor(large ? 0.6 : 0.7)
    }
    .frame(maxWidth: .infinity, alignment: .leading)
  }
}

private struct FocusBlockingLine: View {
  let context: ActivityViewContext<FocusSessionAttributes>

  var body: some View {
    if showsBlock(context) {
      HStack(spacing: 5) {
        Image(systemName: "lock.fill")
          .font(.system(size: 11, weight: .semibold))
          .foregroundStyle(FoquiActivity.secondary)
          .accessibilityHidden(true)
        Text(context.attributes.blockingTitle)
          .font(.caption)
          .foregroundStyle(FoquiActivity.secondary)
          .lineLimit(1)
          .minimumScaleFactor(0.75)
          .frame(maxWidth: .infinity, alignment: .leading)
      }
    }
  }
}

private struct FocusStatusLine: View {
  let context: ActivityViewContext<FocusSessionAttributes>

  var body: some View {
    let text = statusText(context)
    if !text.isEmpty {
      HStack(spacing: 5) {
        Circle()
          .fill(statusColor(context))
          .frame(width: 6, height: 6)
        Text(text)
          .font(.caption2)
          .foregroundStyle(FoquiActivity.secondary)
          .lineLimit(1)
          .minimumScaleFactor(0.8)
          .frame(maxWidth: .infinity, alignment: .leading)
      }
      .frame(height: 14, alignment: .leading)
    }
  }
}

private struct FocusCountdown: View {
  let context: ActivityViewContext<FocusSessionAttributes>
  var prominent = false

  var body: some View {
    if prominent {
      // Stay at the text's own width, capped so an hours-long countdown
      // scales down instead of pushing the label off the card.
      countdown
        .lineLimit(1)
        .minimumScaleFactor(0.55)
        .allowsTightening(true)
        .multilineTextAlignment(.trailing)
        .frame(maxWidth: 142, alignment: .trailing)
        .fixedSize(horizontal: true, vertical: false)
    } else {
      countdown
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .multilineTextAlignment(.trailing)
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
  }

  private var timeFont: Font {
    prominent
      ? .system(size: 30, weight: .semibold)
      : .title3.weight(.semibold)
  }

  @ViewBuilder
  private var countdown: some View {
    if let endsAt = context.state.endsAt, endsAt > Date(), !isOver(context), !context.state.paused {
      Text(timerInterval: Date()...endsAt, countsDown: true)
        .font(timeFont)
        .monospacedDigit()
        .foregroundStyle(FoquiActivity.violet)
    } else if context.state.endsAt == nil,
              let startedAt = context.state.startedAt,
              !context.state.paused,
              !isOver(context) {
      Text(startedAt, style: .timer)
        .font(timeFont)
        .monospacedDigit()
        .foregroundStyle(FoquiActivity.violet)
    } else if context.state.paused, let pauseEndsAt = context.state.pauseEndsAt, pauseEndsAt > Date() {
      Text(timerInterval: Date()...pauseEndsAt, countsDown: true)
        .font(timeFont)
        .monospacedDigit()
        .foregroundStyle(FoquiActivity.violet)
    } else if context.state.paused, !context.state.detail.isEmpty {
      Text(context.state.detail)
        .font(timeFont)
        .monospacedDigit()
        .foregroundStyle(FoquiActivity.violet)
    } else if isOver(context) {
      // The end alert keeps its sentence. This slot stays a clock.
      Text("00:00")
        .font(timeFont)
        .monospacedDigit()
        .foregroundStyle(FoquiActivity.violet)
    }
  }
}

/// The system draws this bar and keeps filling it after Foqui is closed.
/// A custom style is painted once, so it would stay at the fill it had when
/// the activity was posted.
private struct FocusProgress: View {
  let context: ActivityViewContext<FocusSessionAttributes>

  var body: some View {
    progress
      .progressViewStyle(.linear)
      .tint(FoquiActivity.violet)
      .labelsHidden()
      .scaleEffect(y: 2, anchor: .center)
      .frame(maxWidth: .infinity)
      .frame(height: 6)
      .background(FoquiActivity.track, in: Capsule())
      .clipShape(Capsule())
  }

  @ViewBuilder
  private var progress: some View {
    if context.state.paused,
       let start = context.state.pauseStartedAt,
       let end = context.state.pauseEndsAt,
       end > start,
       !isOver(context) {
      ProgressView(timerInterval: start...end, countsDown: false)
    } else if let start = context.state.startedAt,
       let end = context.state.endsAt,
       end > start,
       !context.state.paused,
       !isOver(context) {
      ProgressView(timerInterval: start...end, countsDown: false)
    } else {
      ProgressView(value: isOver(context) ? 1 : context.state.progress)
    }
  }
}

private func showsProgress(_ context: ActivityViewContext<FocusSessionAttributes>) -> Bool {
  context.state.endsAt != nil ||
    isOver(context) ||
    (context.state.paused && context.state.pauseEndsAt != nil)
}

private func showsBlock(_ context: ActivityViewContext<FocusSessionAttributes>) -> Bool {
  !isOver(context) && !context.state.paused && !context.attributes.blockingTitle.isEmpty
}

private func isOver(_ context: ActivityViewContext<FocusSessionAttributes>) -> Bool {
  if context.state.finished { return true }
  if #available(iOS 16.2, *) { return context.isStale }
  return false
}

private struct FoquiMark: View {
  let size: CGFloat

  var body: some View {
    Image("Foqui")
      .renderingMode(.original)
      .resizable()
      .scaledToFit()
      .frame(width: size, height: size)
  }
}

private func statusText(_ context: ActivityViewContext<FocusSessionAttributes>) -> String {
  if isOver(context) { return context.attributes.finishedBody }
  return context.state.status
}

private func statusColor(_ context: ActivityViewContext<FocusSessionAttributes>) -> Color {
  if isOver(context) { return FoquiActivity.violet }
  if context.state.paused { return FoquiActivity.paused }
  return FoquiActivity.live
}
