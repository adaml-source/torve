import SwiftUI
import shared

struct CategoryManagerSheet: View {
    let wrapper: ChannelsViewModelWrapper
    @StateObject private var index = LiveCategoryIndex()
    @State private var expanded = Set<String>()
    @State private var search = ""

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack {
                        Button("Show All") { wrapper.showAllCategories() }
                            .disabled(index.hidden.isEmpty)
                        Spacer()
                        Button("Hide All") { wrapper.hideAllCategories() }
                    }
                    .buttonStyle(.borderless)
                    .frame(minHeight: 44)
                }

                ForEach(index.sections) { country in
                    Section {
                        countryRow(country)
                        if expanded.contains(country.id) || country.matchesByName {
                            ForEach(country.names, id: \.self) { name in
                                Toggle(name, isOn: Binding(
                                    get: { !index.hidden.contains(name) },
                                    set: { value in
                                        if value == index.hidden.contains(name) { wrapper.toggleHiddenCategory(name) }
                                    }
                                ))
                                .frame(minHeight: 44)
                            }
                        }
                    }
                }
            }
            .onReceive(wrapper.$state) { index.update($0) }
            .searchable(text: $search, prompt: "Find a country or category")
            .task(id: search) {
                if !search.isEmpty { try? await Task.sleep(for: .milliseconds(120)) }
                if !Task.isCancelled { index.search(search) }
            }
            .localizedNavigationTitle("Manage Categories")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { wrapper.setCategoryManagerVisible(false) }.accessibilityIdentifier("channels.categories.done")
                }
            }
        }
    }

    private func countryRow(_ country: LiveCategoryIndex.Country) -> some View {
        let code = country.id
        let open = expanded.contains(code) || country.matchesByName
        return HStack(spacing: 12) {
            Button {
                if !expanded.insert(code).inserted { expanded.remove(code) }
            } label: {
                HStack(spacing: 12) {
                    if !country.matchesByName {
                        Image(systemName: open ? "chevron.down" : "chevron.forward")
                            .font(.caption.bold()).frame(width: 14)
                            .foregroundStyle(AppleAccessTheme.accent)
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text(country.label).font(.headline)
                        AppleUIText("\(country.enabledCount) of \(country.total) categories enabled")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("channels.expand.\(code)")
            .accessibilityValue(open ? Text("Expanded") : Text("Collapsed"))
            .disabled(country.matchesByName)
            if !code.isEmpty && !country.matchesByName {
                Toggle(country.label, isOn: Binding(
                    get: { country.enabledCount > 0 },
                    set: { wrapper.setCountryVisible(code, visible: $0) }
                )).labelsHidden().accessibilityIdentifier("channels.country.\(code)")
            }
        }
    }
}
