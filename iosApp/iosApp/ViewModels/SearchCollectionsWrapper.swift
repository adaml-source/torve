import Foundation
import shared

@MainActor final class SearchCollectionsWrapper: ObservableObject {
    let viewModel = AppleViewModels.shared.searchCollections()
    @Published var state: SearchCollectionsState
    private var collector: Closeable?
    init() {
        state = viewModel.state.value as! SearchCollectionsState
        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] value in
            DispatchQueue.main.async { if let value = value as? SearchCollectionsState { self?.state = value } }
        }
    }
    deinit { collector?.close() }
    func contains(_ ids: Set<KotlinInt>, _ id: Int32) -> Bool { ids.contains(KotlinInt(int: id)) }
}
