import SwiftUI
import shared

struct StreamingServiceDef: Identifiable {
    let id: Int32
    let name: String
    let brandColor: Color

    var tmdbProviderId: Int32 { id }
}

let allStreamingServices: [StreamingServiceDef] = [
    StreamingServiceDef(id: 8,    name: "Netflix",          brandColor: Color(red: 0.90, green: 0.04, blue: 0.08)),
    StreamingServiceDef(id: 9,    name: "Prime Video",      brandColor: Color(red: 0.00, green: 0.66, blue: 0.88)),
    StreamingServiceDef(id: 337,  name: "Disney+",          brandColor: Color(red: 0.07, green: 0.24, blue: 0.81)),
    StreamingServiceDef(id: 350,  name: "Apple TV+",        brandColor: .black),
    StreamingServiceDef(id: 1899, name: "Max",              brandColor: Color(red: 0.00, green: 0.17, blue: 0.91)),
    StreamingServiceDef(id: 15,   name: "Hulu",             brandColor: Color(red: 0.11, green: 0.91, blue: 0.51)),
    StreamingServiceDef(id: 531,  name: "Paramount+",       brandColor: Color(red: 0.00, green: 0.39, blue: 1.00)),
    StreamingServiceDef(id: 386,  name: "Peacock",          brandColor: .black),
    StreamingServiceDef(id: 283,  name: "Crunchyroll",      brandColor: Color(red: 0.96, green: 0.46, blue: 0.13)),
    StreamingServiceDef(id: 11,   name: "Mubi",             brandColor: Color(red: 0.00, green: 0.11, blue: 0.24)),
    StreamingServiceDef(id: 43,   name: "Starz",            brandColor: .black),
    StreamingServiceDef(id: 37,   name: "Showtime",         brandColor: .red),
    StreamingServiceDef(id: 380,  name: "BritBox",          brandColor: Color(red: 0.02, green: 0.21, blue: 0.38)),
    StreamingServiceDef(id: 258,  name: "Criterion",        brandColor: .black),
    StreamingServiceDef(id: 73,   name: "Tubi",             brandColor: Color(red: 0.97, green: 0.52, blue: 0.00)),
    StreamingServiceDef(id: 300,  name: "Pluto TV",         brandColor: Color(red: 0.00, green: 0.00, blue: 0.20)),
    StreamingServiceDef(id: 613,  name: "Freevee",          brandColor: Color(red: 0.22, green: 0.71, blue: 0.29)),
    StreamingServiceDef(id: 190,  name: "Curiosity Stream", brandColor: Color(red: 0.09, green: 0.64, blue: 0.72)),
    StreamingServiceDef(id: 439,  name: "Shudder",          brandColor: Color(red: 0.00, green: 0.04, blue: 1.00)),
    StreamingServiceDef(id: 30,   name: "WOW",              brandColor: Color(red: 0.12, green: 0.12, blue: 0.12)),
    StreamingServiceDef(id: 298,  name: "RTL+",             brandColor: Color(red: 0.89, green: 0.00, blue: 0.06)),
    StreamingServiceDef(id: 421,  name: "Joyn",             brandColor: Color(red: 0.10, green: 0.90, blue: 0.75)),
    StreamingServiceDef(id: 551,  name: "MagentaTV",        brandColor: Color(red: 0.89, green: 0.00, blue: 0.45)),
]

/// Both Apple apps browse and edit the existing Home/Settings favourites.
@MainActor final class AppleStreamingServicesStore: ObservableObject {
    let home: HomeViewModel
    let catalogue: NowStreamingCatalogue
    @Published private(set) var state: NowStreamingState
    @Published private(set) var selectedServiceIds: Set<Int32> = []
    @Published private(set) var logos: [Int32: String] = [:]
    private var collectors: [Closeable] = []

    init() {
        let sharedHome = KoinViewModelFactory.homeViewModel()
        let sharedCatalogue = sharedHome.nowStreaming
        home = sharedHome
        catalogue = sharedCatalogue
        state = sharedCatalogue.state.value as! NowStreamingState
        collectors = [
            FlowCollectorHelper.shared.collect(flow: catalogue.state) { [weak self] value in
                Task { @MainActor in
                    guard let self, let value = value as? NowStreamingState else { return }
                    self.state = value
                }
            },
            FlowCollectorHelper.shared.collect(flow: home.enabledServiceIds) { [weak self] value in
                Task { @MainActor in
                    let ids = value as? Set<KotlinInt> ?? []
                    self?.selectedServiceIds = Set(ids.map(\.int32Value))
                }
            },
            FlowCollectorHelper.shared.collect(flow: home.providerLogos) { [weak self] value in
                Task { @MainActor in
                    let map = value as? [KotlinInt: String] ?? [:]
                    self?.logos = Dictionary(uniqueKeysWithValues: map.map { ($0.key.int32Value, $0.value) })
                }
            }
        ]
    }
    deinit { collectors.forEach { $0.close() } }
    var services: [StreamingServiceDef] {
        let ids = Set(state.serviceIds.map(\.int32Value))
        return availableServices.filter { ids.contains($0.id) }
    }
    var availableServices: [StreamingServiceDef] {
        guard state.extensionBacked else { return allStreamingServices }
        return state.availableServices.map { service in
            allStreamingServices.first { $0.id == service.id } ??
                StreamingServiceDef(id: service.id, name: service.name, brandColor: .black)
        }
    }
    func logo(_ id: Int32) -> URL? {
        let value = state.availableServices.first { $0.id == id }?.logoUrl ?? logos[id]
        return value.flatMap(URL.init(string:))
    }
    func select(_ id: Int32?) { catalogue.selectProvider(providerId: id.map { KotlinInt(int: $0) }) }
    func toggle(_ service: StreamingServiceDef, enabled: Bool) {
        home.toggleStreamingService(providerId: service.id, enabled: enabled)
    }
}

struct AppleStreamingServiceFilters: View {
    @ObservedObject var store: AppleStreamingServicesStore
    let configure: () -> Void
    #if os(tvOS)
    var focusBinding: FocusState<String?>.Binding? = nil
    private let diameter: CGFloat = 80
    #else
    private let diameter: CGFloat = 56
    #endif
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 14) {
                Button(action: configure) { chip(title: "Services", symbol: "gearshape.fill", selected: false) }
                    .accessibilityLabel("Choose favourite streaming services")
                    .accessibilityIdentifier("streaming.configure")
                    #if os(tvOS)
                    .modifier(StreamingFilterFocus(binding: focusBinding, id: "streaming.cog"))
                    #endif
                Button { store.select(nil) } label: {
                    chip(title: "All", symbol: nil, selected: store.state.selectedProviderId == nil)
                }.accessibilityLabel("All favourite streaming services")
                    .accessibilityAddTraits(store.state.selectedProviderId == nil ? .isSelected : [])
                    .accessibilityIdentifier("streaming.filter.all")
                    #if os(tvOS)
                    .modifier(StreamingFilterFocus(binding: focusBinding, id: "streaming.all"))
                    #endif
                ForEach(store.services) { service in
                    let selected = store.state.selectedProviderId?.int32Value == service.id
                    Button { store.select(service.id) } label: {
                        VStack(spacing: 8) {
                            AppleCachedImage(url: store.logo(service.id)) { image in
                                image.resizable().scaledToFit()
                            } placeholder: {
                                Text(service.name).font(AppleTypography.caption.weight(.bold)).multilineTextAlignment(.center).padding(5)
                            }
                            .frame(width: diameter, height: diameter)
                            .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: diameter / 4))
                            .clipShape(RoundedRectangle(cornerRadius: diameter / 4))
                            .overlay(RoundedRectangle(cornerRadius: diameter / 4)
                                .strokeBorder(selected ? AppleAccessTheme.accent : AppleAccessTheme.border, lineWidth: selected ? 3 : 1))
                            Text(service.name).font(AppleTypography.caption).lineLimit(2).multilineTextAlignment(.center)
                        }.frame(width: diameter + 16).foregroundStyle(AppleAccessTheme.text)
                    }.accessibilityLabel(service.name)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                        .accessibilityIdentifier("streaming.filter.\(service.id)")
                        #if os(tvOS)
                        .modifier(StreamingFilterFocus(binding: focusBinding, id: "streaming.service.\(service.id)"))
                        #endif
                }
            }.padding(.vertical, 8)
                #if os(tvOS)
                .padding(.horizontal, 16)
                #else
                .padding(.horizontal)
                #endif
        }
        #if os(tvOS)
        .buttonStyle(.card).scrollClipDisabled()
        #else
        .buttonStyle(.plain)
        #endif
        .task { store.home.refreshProviderLogos() }
        .onChange(of: store.state.region) { _, _ in store.home.refreshProviderLogos() }
    }
    private func chip(title: String, symbol: String?, selected: Bool) -> some View {
        VStack(spacing: 8) {
            Group {
                if let symbol { Image(systemName: symbol).font(AppleTypography.title3) }
                else { Text(LocalizedStringKey(title)).font(AppleTypography.headline) }
            }.frame(width: diameter, height: diameter)
                .background(AppleAccessTheme.surface, in: Circle())
                .overlay(Circle().strokeBorder(selected ? AppleAccessTheme.accent : AppleAccessTheme.border, lineWidth: selected ? 3 : 1))
            Text(LocalizedStringKey(title)).font(AppleTypography.caption).lineLimit(2)
        }.frame(width: diameter + 16).foregroundStyle(AppleAccessTheme.text)
    }
}

#if os(tvOS)
private struct StreamingFilterFocus: ViewModifier {
    let binding: FocusState<String?>.Binding?
    let id: String
    @ViewBuilder func body(content: Content) -> some View {
        if let binding { content.focused(binding, equals: id) }
        else { content }
    }
}
#endif
