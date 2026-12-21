import Foundation
import UIKit
import Darwin

@MainActor final class iOSPlaybackDiagnostics {
    static let shared = iOSPlaybackDiagnostics()
    let journal: ApplePlaybackJournal
    private var observers: [NSObjectProtocol] = []
    private var lastSample: TimeInterval = -.infinity
    private var snapshot = ApplePlaybackJournal.Snapshot(engine: .compatibility, state: .preparing,
        positionSeconds: 0, durationSeconds: 0, footprintMiB: nil, live: false)

    private init() {
        let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        journal = ApplePlaybackJournal(file: directory.appendingPathComponent("Torve/playback-journal.json"),
            build: Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "unknown")
        for (notification, event) in [
            (UIApplication.didReceiveMemoryWarningNotification, ApplePlaybackJournal.Event.memoryWarning),
            (UIApplication.didEnterBackgroundNotification, .background),
            (UIApplication.willEnterForegroundNotification, .foreground)
        ] {
            observers.append(NotificationCenter.default.addObserver(forName: notification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in self?.record(event) }
            })
        }
    }

    func begin(_ engine: ApplePlaybackEngine) {
        sample(engine); journal.begin(snapshot)
    }
    func update(_ engine: ApplePlaybackEngine, event: ApplePlaybackJournal.Event = .checkpoint) {
        let now = ProcessInfo.processInfo.systemUptime
        guard event != .checkpoint || now - lastSample >= 5 else { return }
        lastSample = now; sample(engine); journal.append(event, snapshot: snapshot)
    }
    private func record(_ event: ApplePlaybackJournal.Event) {
        snapshot = .init(engine: snapshot.engine, state: snapshot.state, positionSeconds: snapshot.positionSeconds,
            durationSeconds: snapshot.durationSeconds, footprintMiB: Self.footprintMiB(), live: snapshot.live)
        journal.append(event, snapshot: snapshot)
    }
    private func sample(_ engine: ApplePlaybackEngine) {
        let state: ApplePlaybackJournal.Snapshot.State = engine.failure != nil ? .failed : engine.ended ? .ended :
            engine.buffering ? .buffering : engine.playing ? .playing : engine.duration > 0 ? .paused : .preparing
        snapshot = .init(engine: engine.mode == .native ? .native : .compatibility, state: state,
            positionSeconds: Self.seconds(engine.position), durationSeconds: Self.seconds(engine.duration),
            footprintMiB: Self.footprintMiB(), live: engine.isLiveEdge)
    }
    private static func seconds(_ value: Double) -> Int {
        guard value.isFinite, value > 0 else { return 0 }
        return Int(min(value, 315_360_000))
    }
    private static func footprintMiB() -> Int? {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? Int(info.phys_footprint / 1_048_576) : nil
    }
}
