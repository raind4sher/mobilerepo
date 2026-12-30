import SwiftUI
import UIKit
import Combine

// TEMP: battery lock for one test build. Remove when the user says so.
private let batteryLockPercent = 50

final class BatteryLockMonitor: ObservableObject {
    @Published var percent: Int? = nil

    private var cancellables = Set<AnyCancellable>()
    private var timer: Timer?

    init() {
        UIDevice.current.isBatteryMonitoringEnabled = true
        update()
        let center = NotificationCenter.default
        center.publisher(for: UIDevice.batteryLevelDidChangeNotification)
            .merge(with: center.publisher(for: UIDevice.batteryStateDidChangeNotification))
            .receive(on: RunLoop.main)
            .sink { [weak self] _ in self?.update() }
            .store(in: &cancellables)
        timer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            self?.update()
        }
    }

    deinit {
        timer?.invalidate()
    }

    private func update() {
        let level = UIDevice.current.batteryLevel
        guard level >= 0 else { return }
        let value = Int((level * 100).rounded())
        if value != percent {
            percent = value
        }
    }

    var isLocked: Bool {
        guard let percent else { return false }
        return percent <= batteryLockPercent
    }
}

struct BatteryLockGate<Content: View>: View {
    @StateObject private var monitor = BatteryLockMonitor()
    private let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        ZStack {
            content
                .opacity(monitor.isLocked ? 0 : 1)
                .allowsHitTesting(!monitor.isLocked)

            if monitor.isLocked {
                BatteryLockScreen(percent: monitor.percent ?? 0)
                    .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.25), value: monitor.isLocked)
    }
}

private struct BatteryLockScreen: View {
    let percent: Int

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    Color(red: 0.11, green: 0.02, blue: 0.03),
                    Color(red: 0.03, green: 0.03, blue: 0.04)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()

            VStack(spacing: 24) {
                BatteryGlyph(percent: percent)
                    .frame(width: 160, height: 78)

                Text("GO CHARGE")
                    .font(.custom("delagothicone-regular", size: 46))
                    .foregroundStyle(Color(red: 1, green: 0.23, blue: 0.19))
                    .multilineTextAlignment(.center)

                Text("\(percent)%")
                    .font(.system(size: 22, weight: .semibold, design: .rounded))
                    .foregroundStyle(.white.opacity(0.85))

                Text("mish is locked until your battery hits 51%.\nplug in and let it charge.")
                    .font(.system(size: 15, weight: .medium, design: .rounded))
                    .foregroundStyle(.white.opacity(0.6))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
            }
        }
    }
}

private struct BatteryGlyph: View {
    let percent: Int

    var body: some View {
        HStack(spacing: 5) {
            GeometryReader { geo in
                let inset: CGFloat = 6
                let barColor = Color(red: 1, green: 0.23, blue: 0.19)
                let fillWidth = max(0, (geo.size.width - inset * 2) * CGFloat(min(max(percent, 0), 100)) / 100)
                let fillHeight = max(0, geo.size.height - inset * 2)

                ZStack(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(Color.white.opacity(0.85), lineWidth: 3)

                    if fillWidth > 0 {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(barColor)
                            .frame(width: fillWidth, height: fillHeight)
                            .offset(x: inset)
                    }
                }
            }

            RoundedRectangle(cornerRadius: 4, style: .continuous)
                .fill(Color.white.opacity(0.85))
                .frame(width: 8, height: 28)
        }
    }
}
