import ActivityKit
import Foundation

/// Shared between the app and the lyrics widget extension.
struct LyricsActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var title: String
        var artist: String
        var currentLine: String
        var nextLine: String
        var isPlaying: Bool
    }
}
