import ActivityKit
import SwiftUI
import WidgetKit

@main
struct MishLyricsWidgets: WidgetBundle {
    var body: some Widget {
        MishLyricsLiveActivity()
    }
}

struct MishLyricsLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: LyricsActivityAttributes.self) { context in
            LockScreenLyricsView(state: context.state)
                .activityBackgroundTint(Color.black.opacity(0.58))
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Image(systemName: "music.note")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(.white.opacity(0.85))
                        .padding(.leading, 4)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(context.state.title)
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.65))
                        .lineLimit(1)
                        .padding(.trailing, 4)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(spacing: 4) {
                        Text(context.state.currentLine.isEmpty ? "♪" : context.state.currentLine)
                            .font(.system(size: 16, weight: .bold, design: .rounded))
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.center)
                            .lineLimit(2)
                            .minimumScaleFactor(0.75)
                        if !context.state.nextLine.isEmpty {
                            Text(context.state.nextLine)
                                .font(.system(size: 12, weight: .medium, design: .rounded))
                                .foregroundStyle(.white.opacity(0.55))
                                .lineLimit(1)
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.bottom, 4)
                }
            } compactLeading: {
                Image(systemName: "music.note")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(.white)
            } compactTrailing: {
                Text(context.state.currentLine.isEmpty ? "♪" : context.state.currentLine)
                    .font(.system(size: 12, weight: .semibold, design: .rounded))
                    .foregroundStyle(.white.opacity(0.9))
                    .lineLimit(1)
                    .frame(maxWidth: 96, alignment: .trailing)
            } minimal: {
                Image(systemName: "music.note")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(.white)
            }
            .keylineTint(.white)
        }
    }
}

private struct LockScreenLyricsView: View {
    let state: LyricsActivityAttributes.ContentState

    var body: some View {
        // Tick once a second in the widget. The state carries a small batch of
        // upcoming lines, so the card can move to the next line on its own
        // while iOS blocks app updates in the background.
        TimelineView(.periodic(from: Date(), by: 1)) { timeline in
            let now = songTime(at: timeline.date)
            let current = lyricLine(at: now)
            let next = lyricNextLine(after: now)

            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 5) {
                    Image(systemName: state.isPlaying ? "music.note" : "pause.fill")
                        .font(.system(size: 10, weight: .bold))
                    Text(state.title)
                        .font(.system(size: 11, weight: .semibold))
                        .lineLimit(1)
                    Text("· \(state.artist)")
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(.white.opacity(0.55))
                        .lineLimit(1)
                }
                .foregroundStyle(.white.opacity(0.85))

                Text(current)
                    .font(.system(size: 19, weight: .bold, design: .rounded))
                    .foregroundStyle(.white)
                    .lineLimit(2)
                    .minimumScaleFactor(0.7)
                    .fixedSize(horizontal: false, vertical: true)

                if !next.isEmpty {
                    Text(next)
                        .font(.system(size: 13, weight: .medium, design: .rounded))
                        .foregroundStyle(.white.opacity(0.55))
                        .lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
    }

    /// Song position in seconds at a given wall-clock time.
    private func songTime(at date: Date) -> Double {
        guard state.isPlaying,
              state.anchorDate.timeIntervalSince1970 > 1_000_000_000 else {
            return state.anchorTime
        }
        return state.anchorTime + max(0, date.timeIntervalSince(state.anchorDate))
    }

    private func lyricLine(at time: Double) -> String {
        guard !state.lines.isEmpty else {
            return state.currentLine.isEmpty ? "♪" : state.currentLine
        }
        guard let index = state.lines.lastIndex(where: { $0.time <= time }) else {
            return "♪"
        }
        let text = state.lines[index].text
        return text.isEmpty ? "♪" : text
    }

    private func lyricNextLine(after time: Double) -> String {
        guard !state.lines.isEmpty else { return state.nextLine }
        let index = state.lines.lastIndex(where: { $0.time <= time }) ?? -1
        let next = index + 1
        guard state.lines.indices.contains(next) else { return "" }
        return state.lines[next].text
    }
}
