import Foundation

/// Refresh callers await one reconciliation rather than reading half-refreshed access.
@MainActor final class AppleSubscriptionRefreshGate {
    private var flight: (id: UUID, generation: Int, task: Task<Void, Never>)?
    private var revision = 0
    func run(generation: Int, afterCurrent: Bool = false, operation: @escaping @MainActor () async -> Void) async {
        if let current = flight, current.generation != generation { cancel() }
        let revision = self.revision
        if let current = flight, current.generation == generation {
            await current.task.value
            guard revision == self.revision, !Task.isCancelled else { return }
            if !afterCurrent { return }
            if flight?.id == current.id { flight = nil }
        }
        if Task.isCancelled || revision != self.revision { return }
        if let current = flight, current.generation == generation {
            await current.task.value
            return
        }
        flight?.task.cancel()
        let id = UUID()
        let task = Task { @MainActor in await operation() }
        flight = (id, generation, task)
        await task.value
        if flight?.id == id { flight = nil }
    }
    func cancel() { revision += 1; flight?.task.cancel(); flight = nil }
}

enum AppleSubscriptionLeasePolicy {
    /// A refund/upgrade of an older billing period does not revoke a later renewal.
    static func affectedByRevocation(transactionExpiry: Int64?, leaseExpiry: Int64?) -> Bool {
        guard let transactionExpiry, let leaseExpiry else { return true }
        return transactionExpiry >= leaseExpiry
    }
}
