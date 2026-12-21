import Foundation
import shared

final class SearchViewModelWrapper: ObservableObject {
    let viewModel = AppleViewModels.shared.resolve(name: "SearchViewModel") as! SearchViewModel
    @Published var state: SearchUiState
    private var collector: Closeable?
    init() {
        state = viewModel.state.value as! SearchUiState
        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] value in
            DispatchQueue.main.async { if let value = value as? SearchUiState { self?.state = value } }
        }
    }
    deinit { collector?.close() }
    func filter(type: String, minimum: Float, from: Int32, to: Int32, sort: String) {
        AppleViewModels.shared.nativeFeatures().searchFilter(vm: viewModel, type: type, minimum: minimum, from: from, to: to, sort: sort)
    }
}
