import SwiftUI
import shared

/// The same read-only metadata and comments are available on phone and television.
struct ContentCommunityPanel: View {
    let item: MediaItem
    var connectTrakt: (() -> Void)? = nil
    @State private var autoReviews = false
    private var permissionKey: String {
        "Torve.community.reviews.v1." + AppleViewModels.shared.nativeFeatures().owner()
    }
    #if DEBUG
    var reviewComments: [ContentComment]? = nil
    #endif
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var facts: [ContentFact] = []
    @State private var comments: [ContentComment] = []
    @State private var page: Int32 = 0
    @State private var more = false
    @State private var loading = false
    @State private var factsFailed = false
    @State private var commentsFailed = false
    @State private var showingComments = false
    @State private var activeIdentity = ""
    @State private var opened: ContentComment?
    @State private var commentsPermitted = false
    @State private var blockedAuthors: [String] = []
    @State private var showingBlocked = false
    @State private var reportTarget: ContentComment?
    @State private var reportReason = "Harassment or hate"
    @State private var reporting = false
    @State private var safetyMessage: String?
    @State private var safetyError: String?
    private var identity: String { "\(AppleViewModels.shared.nativeFeatures().owner()):\(item.type):\(item.id):\(item.imdbId ?? ""):\(preferences.state.appLanguage.code):\(preferences.state.traktConnected)" }
    private var canReadTrakt: Bool {
        #if DEBUG
        if reviewComments != nil { return true }
        #endif
        return !ExtensionRuntimePolicy.shared.userMetadataOnly || preferences.state.traktConnected
    }
    private var factsIdentity: String {
        let local = [item.status ?? "", item.releaseDate ?? "", item.year?.stringValue ?? "",
                     item.runtime?.stringValue ?? "", item.studios.map(\.name).joined(separator: ",")]
        return identity + "|" + local.joined(separator: "|")
    }
    private var imdbReviews: URL? {
        let id = item.imdbId ?? (item.id.hasPrefix("imdb:") ? String(item.id.dropFirst(5)) : item.id)
        guard id.range(of: "^tt[0-9]+$", options: .regularExpression) != nil else { return nil }
        return URL(string: "https://www.imdb.com/title/\(id)/reviews/")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if canReadTrakt || imdbReviews != nil || connectTrakt != nil {
                Text("Reviews").font(AppleTypography.title3.weight(.semibold))
            }
            if canReadTrakt {
            if !commentsPermitted {
                Text("Torve filters Trakt comments and public author names through its moderation service. You can hide, report or block them.").font(AppleTypography.footnote).foregroundStyle(.secondary)
                Button {
                    commentsPermitted = true
                    Task { await loadComments(reset: true) }
                } label: { Label("Show Trakt reviews", systemImage: "text.bubble").frame(minHeight: 44) }
                    .accessibilityIdentifier("detail.comments.load")
            }
            if let safetyMessage { Text(safetyMessage).font(AppleTypography.footnote).foregroundStyle(.secondary) }
            if let safetyError { Text(safetyError).font(AppleTypography.footnote).foregroundStyle(.red) }
            if loading && page == 0 { ProgressView("Loading reviews…") }
            if commentsFailed {
                Text("Comments could not be loaded.").foregroundStyle(.secondary)
                Button("Retry comments") { Task { await loadComments(reset: page == 0) } }
            } else if commentsPermitted && !loading && comments.isEmpty {
                Text("No reviews to show for this title. Hidden and filtered comments stay private.").foregroundStyle(.secondary)
            }
            #if os(iOS)
            if !comments.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(comments, id: \.id) { comment in
                            commentCard(comment, preview: true)
                                .containerRelativeFrame(.horizontal)
                        }
                    }.scrollTargetLayout()
                }
                .scrollTargetBehavior(.viewAligned)
                .accessibilityIdentifier("detail.comments.carousel")
            }
            #else
            ForEach(Array(comments.prefix(2)), id: \.id) { comment in commentCard(comment) }
            #endif
            if !comments.isEmpty {
                Button("See all comments") { showingComments = true }.accessibilityIdentifier("detail.comments.all")
            }
            if more && !loading {
                Button("Load more filtered comments") { Task { await loadComments(reset: false) } }
            }
            if commentsPermitted {
                #if os(iOS)
                Toggle("Load Trakt reviews automatically for this profile", isOn: Binding(
                    get: { autoReviews }, set: { enabled in
                        guard identity == activeIdentity else { return }
                        autoReviews = enabled
                        UserDefaults.standard.set(enabled, forKey: permissionKey)
                    }
                )).font(AppleTypography.footnote).accessibilityIdentifier("detail.comments.automatic")
                #endif
                HStack(spacing: 16) {
                    Button("Blocked authors (\(blockedAuthors.count))") { showingBlocked = true }
                    Link("Contact support", destination: URL(string: "https://torve.app/support.html")!)
                }.font(AppleTypography.footnote).frame(minHeight: 44)
            }
            } else if let connectTrakt {
                Button(action: connectTrakt) {
                    Label("Connect Trakt to read reviews here", systemImage: "text.bubble").frame(minHeight: 44)
                }.accessibilityIdentifier("detail.comments.connect")
            } else {
                Text("Connect Trakt in Settings to read community comments.").font(AppleTypography.footnote).foregroundStyle(.secondary)
            }
            if let imdbReviews {
                Link(destination: imdbReviews) {
                    Label("IMDb reviews", systemImage: "arrow.up.right.square")
                        .font(AppleTypography.footnote).frame(minHeight: 44)
                }.accessibilityIdentifier("detail.reviews.imdb")
            }
            if factsFailed || !facts.isEmpty {
                Text("Details").font(AppleTypography.title3.weight(.semibold))
                    .padding(.top, 8).accessibilityIdentifier("detail.facts")
            }
            if factsFailed {
                Text("Some details could not be loaded.").foregroundStyle(.secondary)
                Button("Retry details") { Task { await loadFacts() } }
            }
            ForEach(facts, id: \.label) { fact in
                HStack(alignment: .top, spacing: 16) {
                    Text(LocalizedStringKey(fact.label)).fontWeight(.medium)
                    Spacer(minLength: 8)
                    Text(formatted(fact)).foregroundStyle(.secondary).multilineTextAlignment(.trailing)
                }.font(AppleTypography.subheadline).padding(.vertical, 5)
                Divider()
            }
        }
        .modifier(AppleCommunityControls())
        .task(id: identity) {
            activeIdentity = identity
            comments = []; page = 0; more = false; opened = nil; loading = false; factsFailed = false; commentsFailed = false
            commentsPermitted = false; blockedAuthors = []; reportTarget = nil; showingComments = false
            safetyMessage = nil; safetyError = nil
            #if os(iOS)
            autoReviews = canReadTrakt && UserDefaults.standard.bool(forKey: permissionKey)
            commentsPermitted = autoReviews
            #endif
            let owner = AppleViewModels.shared.nativeFeatures().owner()
            if let state = try? await AppleViewModels.shared.nativeFeatures().communitySafety(expectedOwner: owner), owner == AppleViewModels.shared.nativeFeatures().owner(),
               activeIdentity == identity, !Task.isCancelled {
                blockedAuthors = state.blockedAuthors
            }
            if autoReviews && activeIdentity == identity && !Task.isCancelled { await loadComments(reset: true) }
        }
        .task(id: factsIdentity) { facts = []; factsFailed = false; await loadFacts() }
        .sheet(isPresented: $showingComments) {
            ScrollView {
                VStack(alignment: .leading, spacing: 36) {
                    HStack { Text("Trakt comments").font(AppleTypography.title2); Spacer(); Button("Done") { showingComments = false } }
                    ForEach(comments, id: \.id) { comment in commentCard(comment) }
                    if commentsFailed { Text("Comments could not be loaded.") }
                    if more || commentsFailed {
                        Button(loading ? "Loading…" : "Load more comments") { Task { await loadComments(reset: false) } }.disabled(loading)
                    }
                }.padding(40)
            }.modifier(AppleCommunityControls(modal: true)).sheet(item: commentSelection) { commentText($0) }
        }
        .sheet(item: Binding(get: { showingComments ? nil : commentSelection.wrappedValue }, set: { commentSelection.wrappedValue = $0 })) { selection in
            commentText(selection)
        }
        .sheet(isPresented: $showingBlocked) {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    HStack { Text("Blocked Trakt authors").font(AppleTypography.title2); Spacer(); Button("Done") { showingBlocked = false } }
                    Text("Blocking hides this author's comments in this Torve profile. It does not change your Trakt account.").font(AppleTypography.footnote).foregroundStyle(.secondary)
                    if blockedAuthors.isEmpty { Text("No blocked authors.") }
                    ForEach(blockedAuthors, id: \.self) { author in
                        HStack { Text(author); Spacer(); Button("Unblock") { Task { await setBlocked(author, blocked: false) } } }
                    }
                }.padding(40)
            }.modifier(AppleCommunityControls(modal: true))
        }
    }

    private var commentSelection: Binding<CommentSelection?> {
        Binding(get: { opened.map { CommentSelection(value: $0) } }, set: { opened = $0?.value })
    }
    private func commentText(_ selection: CommentSelection) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack { Text(selection.value.author).font(AppleTypography.headline); Spacer(); Button("Done") { opened = nil } }
                if reportTarget?.id == selection.value.id { reportForm(selection.value) }
                else {
                    AppleUIText(selection.value.comment.replacingOccurrences(of: "[spoiler]", with: "", options: .caseInsensitive).replacingOccurrences(of: "[/spoiler]", with: "", options: .caseInsensitive))
                    AppleUIText("Trakt · \(selection.value.createdAt.prefix(10)) · \(selection.value.likes) likes").font(AppleTypography.caption).foregroundStyle(.secondary)
                    safetyActions(selection.value)
                }
            }.padding(40)
        }.modifier(AppleCommunityControls(modal: true))
    }

    private func commentCard(_ value: ContentComment, preview: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 24) {
        Button { reportTarget = nil; opened = value } label: {
            VStack(alignment: .leading, spacing: 10) {
                HStack { Text(value.author).fontWeight(.semibold).lineLimit(1); Spacer()
                    if let rating = value.userRating { Text("\(rating)/10").foregroundStyle(.green) }
                }
                AppleUIText(value.containsSpoilers ? "Contains spoilers · Select to reveal" : value.comment)
                    .lineLimit(preview ? 4 : 5, reservesSpace: preview)
                AppleUIText("\(value.createdAt.prefix(10)) · \(value.likes) likes").font(AppleTypography.caption).foregroundStyle(.secondary)
            }.frame(maxWidth: .infinity, alignment: .leading).padding(24)
        }.buttonStyle(AppleCommunityCardStyle()).accessibilityIdentifier("detail.comment.\(value.id)")
        safetyActions(value)
        }
    }

    private func safetyActions(_ value: ContentComment) -> some View {
        HStack(spacing: 20) {
            Button("Report") { reportReason = "Harassment or hate"; safetyError = nil; reportTarget = value; opened = value }
                .accessibilityIdentifier("detail.comment.report.\(value.id)")
            Button("Hide") { Task { await hide(value) } }
            Button("Block author") { Task { await setBlocked(value.user.username, blocked: true) } }
                .disabled(value.user.username.isEmpty).accessibilityIdentifier("detail.comment.block.\(value.id)")
        }.font(AppleTypography.footnote).padding(.top, 4).padding(.bottom, 16)
    }
    private func reportForm(_ comment: ContentComment) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            Text("Report this Trakt comment").font(AppleTypography.headline)
            Text("Send the public comment link, author name and reason to Torve support. Your Torve account and email identify the report so support can respond. No viewing history, credentials or diagnostic logs are included. The comment is hidden from this profile immediately; support can remove violations across Torve.").font(AppleTypography.footnote).foregroundStyle(.secondary)
            #if os(tvOS)
            TVValuePicker(title: "Reason", identifier: "detail.comment.report.reason", selection: $reportReason,
                options: ["Harassment or hate", "Sexual or violent content", "Spam or scam", "Other objectionable content"].map { ($0, $0) })
            #else
            Picker("Reason", selection: $reportReason) {
                ForEach(["Harassment or hate", "Sexual or violent content", "Spam or scam", "Other objectionable content"], id: \.self) { Text($0).tag($0) }
            }
            #endif
            if let safetyError { Text(safetyError).foregroundStyle(.red) }
            Button(reporting ? "Sending…" : "Send report") { Task { await sendReport(comment) } }
                .disabled(reporting).accessibilityIdentifier("detail.comment.report.send")
            Button("Cancel") { reportTarget = nil }.disabled(reporting)
            Link("Contact support", destination: URL(string: "https://torve.app/support.html")!)
        }
    }
    @MainActor private func hide(_ comment: ContentComment) async {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        do {
            try await AppleViewModels.shared.nativeFeatures().hideCommunityComment(id: comment.id, expectedOwner: owner)
            guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            comments.removeAll { $0.id == comment.id }; if opened?.id == comment.id { opened = nil }
            safetyMessage = "Comment hidden from this profile."
        } catch { if owner == AppleViewModels.shared.nativeFeatures().owner() { safetyError = "Could not hide the comment. Try again." } }
    }
    @MainActor private func setBlocked(_ author: String, blocked: Bool) async {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        do {
            try await AppleViewModels.shared.nativeFeatures().blockCommunityAuthor(author: author, blocked: blocked, expectedOwner: owner)
            let state = try await AppleViewModels.shared.nativeFeatures().communitySafety(expectedOwner: owner)
            guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            blockedAuthors = state.blockedAuthors
            comments.removeAll { blockedAuthors.contains($0.user.username.lowercased()) }
            if blocked { opened = nil; safetyMessage = "Author blocked in this profile." }
            else if commentsPermitted { await loadComments(reset: true) }
        } catch { if owner == AppleViewModels.shared.nativeFeatures().owner() { safetyError = "Could not update blocked authors. Try again." } }
    }
    @MainActor private func sendReport(_ comment: ContentComment) async {
        guard !reporting else { return }; reporting = true; safetyError = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        defer { reporting = false }
        do {
            let receipt = try await AppleViewModels.shared.nativeFeatures().reportCommunityComment(comment: comment, reason: reportReason, expectedOwner: owner)
            guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            comments.removeAll { $0.id == comment.id }; reportTarget = nil; opened = nil
            safetyMessage = "Report sent to Torve support. Reference: \(receipt)."
        } catch {
            guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            comments.removeAll { $0.id == comment.id }
            safetyError = "The report was not delivered. The comment is hidden in this profile. Try sending again or contact support."
        }
    }
    @MainActor private func loadFacts() async {
        let key = factsIdentity
        do {
            let rows = try await AppleViewModels.shared.nativeFeatures().contentFacts(item: item)
            guard key == factsIdentity, !Task.isCancelled else { return }
            facts = rows; factsFailed = false
        } catch { if key == factsIdentity && !Task.isCancelled { factsFailed = true } }
    }
    @MainActor private func loadComments(reset: Bool) async {
        guard canReadTrakt, commentsPermitted, !loading else { return }; loading = true
        let key = identity
        defer { if key == activeIdentity { loading = false } }
        do {
            let owner = AppleViewModels.shared.nativeFeatures().owner()
            let result: ContentCommentPage
            #if DEBUG
            if let reviewComments {
                let filtered = try await AppleViewModels.shared.nativeFeatures().filterCommunityComments(comments: reviewComments, expectedOwner: owner)
                result = ContentCommentPage(items: filtered, page: 1, hasMore: false)
            } else {
                result = try await AppleViewModels.shared.nativeFeatures().moderatedComments(item: item, page: reset ? 1 : page + 1, expectedOwner: owner)
            }
            #else
            result = try await AppleViewModels.shared.nativeFeatures().moderatedComments(item: item, page: reset ? 1 : page + 1, expectedOwner: owner)
            #endif
            guard key == identity, key == activeIdentity, owner == AppleViewModels.shared.nativeFeatures().owner(), !Task.isCancelled else { return }
            let previous = reset ? [] : comments
            var seen = Set(previous.map(\.id))
            comments = previous + result.items.filter { seen.insert($0.id).inserted }
            page = result.page; more = result.hasMore; commentsFailed = false
        } catch { if key == activeIdentity && !Task.isCancelled { commentsFailed = true } }
    }
    private func formatted(_ fact: ContentFact) -> String {
        if fact.label.hasSuffix("(USD)"), let amount = Int64(fact.value) {
            return amount.formatted(.currency(code: "USD").precision(.fractionLength(0)))
        }
        if fact.label == "Origin country", fact.value.count == 2 {
            return Locale.current.localizedString(forRegionCode: fact.value) ?? fact.value
        }
        if fact.label == "Original language" { return Locale.current.localizedString(forLanguageCode: fact.value.lowercased()) ?? fact.value }
        return fact.value
    }
}
private struct CommentSelection: Identifiable { let value: ContentComment; var id: Int64 { value.id } }

private struct AppleCommunityControls: ViewModifier {
    var modal = false
    func body(content: Content) -> some View {
        #if os(tvOS)
        content.foregroundStyle(AppleAccessTheme.text).tint(AppleAccessTheme.text)
            .buttonStyle(AppleAccessButtonStyle(compact: true))
            .background { if modal { AppleAppBackground().ignoresSafeArea() } }
        #else
        content
        #endif
    }
}

private struct AppleCommunityCardStyle: ButtonStyle {
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.foregroundStyle(AppleAccessTheme.text)
            .modifier(AppleGlassSurface(radius: 22, active: focused || configuration.isPressed, interactive: false))
            .focusEffectDisabled()
    }
}

struct RemainingEpisodesBadge: View {
    let count: Int
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        if preferences.state.showRemainingEpisodes && count > 0 {
            Text("+\(count)").font(AppleTypography.caption.weight(.bold)).monospacedDigit()
                .padding(.horizontal, 8).padding(.vertical, 4).foregroundStyle(.white)
                .background(.red, in: RoundedRectangle(cornerRadius: 6))
                .accessibilityLabel("\(count) aired episodes left to watch")
                .accessibilityIdentifier("episodes.remaining")
        }
    }
}

struct SourceStatisticsView: View {
    let rows: [ProviderSourceStat]
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("Source statistics").font(AppleTypography.title2.weight(.semibold))
                Text("Response time measures the provider search, including retries. It is not network ping. Cached counts are reported by providers before deduplication and your filters.")
                    .font(AppleTypography.callout).foregroundStyle(.secondary)
                if rows.isEmpty { Text("No completed provider searches for this lookup yet.") }
                ForEach(Array(rows.enumerated()), id: \.offset) { index, row in
                    VStack(alignment: .leading, spacing: 6) {
                        Text(row.displayName(number: Int32(index + 1))).fontWeight(.semibold)
                        AppleUIText("Found \(row.found) · Cached \(row.cached)")
                        if row.requiresService {
                            Text("This extension returned torrent references. Connect a playback service in the extension and install its configured link.")
                                .font(AppleTypography.caption).foregroundStyle(.secondary)
                        }
                        AppleUIText(row.fromCache ? "Reused search · Previous response \(row.responseMs) ms" : "Response \(row.responseMs) ms")
                        if row.failed {
                            Group {
                                switch row.failure {
                                case .access: Text("Access denied")
                                case .timeout: Text("Request timed out")
                                case .network: Text("Connection interrupted")
                                case .unavailable: Text("Service unavailable")
                                default: Text("Search incomplete")
                                }
                            }.foregroundStyle(.orange)
                        }
                    }.accessibilityElement(children: .combine)
                    Divider()
                }
            }.padding(24)
        }
    }
}
