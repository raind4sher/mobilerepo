import ActivityKit
import Foundation
import UIKit

/// Keeps the Lock Screen Live Activity in sync with the current synced lyric line.
/// iOS only lets the app start a new Live Activity while it is in the foreground.
/// After that, PlayerModel's playback timer updates it while audio keeps running.
final class LyricsLiveActivityManager {
    static let shared = LyricsLiveActivityManager()

    private enum Status { case none, loading, ready, unavailable }

    private var activity: Activity<LyricsActivityAttributes>?
    private var lyricsKey = ""
    private var lines: [LyricLine] = []
    private var status: Status = .none

    private var currentTitle: String?
    private var currentArtist: String?
    private var currentKey: String?
    private var lastTime: TimeInterval = 0
    private var lastPlaying = false
    private var lastState: LyricsActivityAttributes.ContentState?

    private init() {
        if let existing = Activity<LyricsActivityAttributes>.activities.first {
            activity = existing
        }

        // iOS drops most local Live Activity updates while the app is in the background,
        // so the card can be stuck on an old line. Re-sync whenever the app comes back
        // to the foreground (and when the device unlocks while the app is in the background).
        let center = NotificationCenter.default
        center.addObserver(
            forName: UIApplication.didBecomeActiveNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.resync()
        }
        center.addObserver(
            forName: UIApplication.protectedDataDidBecomeAvailableNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.resync()
        }
        center.addObserver(
            forName: UIApplication.willResignActiveNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.pushLatest()
        }
    }

    /// Re-reads the system's Live Activity list (the Activity object can be left
    /// obsolete) and sends the current lyric line again even if the last state
    /// we tried to send matched it.
    private func resync() {
        let current = Activity<LyricsActivityAttributes>.activities.first { candidate in
            candidate.activityState == .active || candidate.activityState == .stale
        }
        activity = current
        lastState = nil
        evaluate()
    }

    /// Forces one update with the current line (used right before the app leaves the foreground).
    private func pushLatest() {
        lastState = nil
        evaluate()
    }

    // MARK: Playback side

    /// Called from PlayerModel's timer and whenever playback, track or time changes.
    func tick(title: String?, artist: String?, time: TimeInterval, isPlaying: Bool) {
        runOnMain {
            guard let title, let artist,
                  !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                self.currentTitle = nil
                self.currentArtist = nil
                self.currentKey = nil
                self.lastPlaying = false
                self.endActivity()
                return
            }

            self.currentTitle = title
            self.currentArtist = artist
            self.currentKey = self.makeKey(artist: artist, title: title)
            self.lastTime = time
            self.lastPlaying = isPlaying
            self.evaluate()
        }
    }

    func stop() {
        runOnMain {
            self.currentTitle = nil
            self.currentArtist = nil
            self.currentKey = nil
            self.lastPlaying = false
            self.endActivity()
        }
    }

    // MARK: Lyrics side

    func lyricsLoading(artist: String, title: String) {
        runOnMain {
            let key = self.makeKey(artist: artist, title: title)
            guard self.currentKey == nil || self.currentKey == key else { return }
            self.lyricsKey = key
            self.lines = []
            self.status = .loading
            self.lastState = nil
            self.evaluate()
        }
    }

    func lyricsReady(artist: String, title: String, lines: [LyricLine]) {
        runOnMain {
            let key = self.makeKey(artist: artist, title: title)
            guard self.currentKey == nil || self.currentKey == key else { return }
            self.lyricsKey = key
            let timed = lines.filter {
                !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }
            self.lines = timed
            self.status = timed.isEmpty ? .unavailable : .ready
            self.lastState = nil
            self.evaluate()
        }
    }

    func lyricsUnavailable(artist: String, title: String) {
        runOnMain {
            let key = self.makeKey(artist: artist, title: title)
            guard self.currentKey == nil || self.currentKey == key else { return }
            self.lyricsKey = key
            self.lines = []
            self.status = .unavailable
            self.lastState = nil
            self.evaluate()
        }
    }

    func reset() {
        runOnMain {
            self.lyricsKey = ""
            self.lines = []
            self.status = .none
            self.lastState = nil
            self.evaluate()
        }
    }

    // MARK: Activity updates

    private func evaluate() {
        guard let title = currentTitle,
              let artist = currentArtist,
              let key = currentKey else {
            endActivity()
            return
        }

        // Lyrics for this track are still loading. If the activity is already up
        // (for example, the next song started while the phone was locked), keep it
        // alive with the new track info instead of ending it.
        if lyricsKey == key && status == .loading {
            guard let activity, activity.activityState == .active || activity.activityState == .stale else {
                return
            }
            let waiting = LyricsActivityAttributes.ContentState(
                title: title,
                artist: artist,
                currentLine: "♪",
                nextLine: "",
                isPlaying: lastPlaying
            )
            guard waiting != lastState else { return }
            lastState = waiting
            logStateSize(waiting)
            let content = ActivityContent(state: waiting, staleDate: nil)
            Task { await activity.update(content) }
            return
        }

        guard status == .ready, lyricsKey == key, !lines.isEmpty else {
            endActivity()
            return
        }

        let state = makeState(title: title, artist: artist, time: lastTime, playing: lastPlaying)

        if let activity, activity.activityState == .active || activity.activityState == .stale {
            guard state != lastState else { return }
            lastState = state
            logStateSize(state)
            let content = ActivityContent(state: state, staleDate: nil)
            Task { await activity.update(content) }
            return
        }

        activity = nil
        lastState = nil

        guard lastPlaying, isAppActive, ActivityAuthorizationInfo().areActivitiesEnabled else {
            return
        }

        do {
            let started = try Activity.request(
                attributes: LyricsActivityAttributes(),
                content: ActivityContent(state: state, staleDate: nil),
                pushType: nil
            )
            activity = started
            lastState = state
            logStateSize(state)
        } catch {
            print("Mish Live Activity failed to start:", error)
        }
    }

    private func endActivity() {
        lastState = nil
        guard let existing = activity else { return }
        activity = nil
        Task { await existing.end(nil, dismissalPolicy: .immediate) }
    }

    private func makeState(
        title: String,
        artist: String,
        time: TimeInterval,
        playing: Bool
    ) -> LyricsActivityAttributes.ContentState {
        let index = lines.lastIndex { $0.time <= time }
        let current: String
        if let index, lines.indices.contains(index) {
            current = cleanLine(lines[index].text)
        } else {
            current = "♪"
        }

        var next = ""
        let start = (index ?? -1) + 1
        if start < lines.count {
            for i in start..<lines.count {
                let text = cleanLine(lines[i].text)
                if text != "♪" {
                    next = text
                    break
                }
            }
        }

        // Rolling window of upcoming lines (current line first). Kept small so
        // the whole state stays far below the 4 KB ActivityKit limit.
        var window: [LyricsActivityAttributes.TimedLine] = []
        var chars = 0
        let startIndex = max(0, index ?? 0)
        let endIndex = min(lines.count, startIndex + 16)
        if startIndex < endIndex {
            for i in startIndex..<endIndex {
                let text = cleanLine(lines[i].text)
                if chars + text.count > 1000 { break }
                chars += text.count
                window.append(
                    LyricsActivityAttributes.TimedLine(
                        time: lines[i].time,
                        text: text
                    )
                )
            }
        }

        return LyricsActivityAttributes.ContentState(
            title: title,
            artist: artist,
            currentLine: current,
            nextLine: next,
            isPlaying: playing,
            lines: window,
            anchorTime: time,
            anchorDate: Date()
        )
    }

    /// Debug helper: prints the encoded state size. Must stay under 4 KB.
    private func logStateSize(_ state: LyricsActivityAttributes.ContentState) {
        if let data = try? JSONEncoder().encode(state) {
            print("Mish Live Activity state bytes:", data.count)
        }
    }

    private func cleanLine(_ raw: String) -> String {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? "♪" : text
    }

    private func makeKey(artist: String, title: String) -> String {
        let a = artist.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return "\(a)|\(t)"
    }

    private var isAppActive: Bool {
        guard Thread.isMainThread else { return false }
        return MainActor.assumeIsolated {
            UIApplication.shared.applicationState == .active
        }
    }

    private func runOnMain(_ block: @escaping () -> Void) {
        if Thread.isMainThread {
            block()
        } else {
            DispatchQueue.main.async {
                block()
            }
        }
    }
}
