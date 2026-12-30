import ActivityKit
import Foundation

/// Shared between the app and the lyrics widget extension.
struct LyricsActivityAttributes: ActivityAttributes {
    /// One synced lyric line with its start time in the song (seconds).
    struct TimedLine: Codable, Hashable {
        var time: Double
        var text: String
    }

    struct ContentState: Codable, Hashable {
        var title: String
        var artist: String
        var currentLine: String
        var nextLine: String
        var isPlaying: Bool
        /// Small rolling window of upcoming lines, so the Lock Screen can move
        /// on by itself while iOS blocks app updates in the background.
        var lines: [TimedLine] = []
        /// Song time (seconds) at the moment this state was made.
        var anchorTime: Double = 0
        /// Wall-clock time that matches `anchorTime`.
        var anchorDate: Date = .distantPast

        // The anchor is only a clock reference. Ignore it when comparing states
        // so the app does not send a new update on every playback tick.
        static func == (lhs: Self, rhs: Self) -> Bool {
            lhs.title == rhs.title
                && lhs.artist == rhs.artist
                && lhs.currentLine == rhs.currentLine
                && lhs.nextLine == rhs.nextLine
                && lhs.isPlaying == rhs.isPlaying
                && lhs.lines == rhs.lines
        }

        func hash(into hasher: inout Hasher) {
            hasher.combine(title)
            hasher.combine(artist)
            hasher.combine(currentLine)
            hasher.combine(nextLine)
            hasher.combine(isPlaying)
            hasher.combine(lines)
        }
    }
}
