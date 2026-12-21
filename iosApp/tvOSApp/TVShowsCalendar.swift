import SwiftUI
import UserNotifications
import CryptoKit
import shared

enum TVEpisodeCalendarDates {
    static func date(_ value: String?) -> Date? {
        guard let value else { return nil }
        let components = value.split(separator: "-", omittingEmptySubsequences: false)
        let parts = components.compactMap { Int($0) }
        guard components.count == 3, parts.count == 3 else { return nil }
        guard let date = Calendar.current.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2], hour: 12)),
              Calendar.current.component(.year, from: date) == parts[0], Calendar.current.component(.month, from: date) == parts[1], Calendar.current.component(.day, from: date) == parts[2] else { return nil }
        return date
    }
    // TMDB supplies an air date, not a reliable broadcast time. The UI explicitly
    // promises the next morning, rather than inventing an exact air time.
    static func reminder(after airDate: Date) -> Date? {
        guard let next = Calendar.current.date(byAdding: .day, value: 1, to: airDate) else { return nil }
        return Calendar.current.date(bySettingHour: 9, minute: 0, second: 0, of: next)
    }
    static func initialDay(in dates: [Date], today: Date = Date()) -> Date {
        let today = Calendar.current.startOfDay(for: today)
        let days = dates.map { Calendar.current.startOfDay(for: $0) }.sorted()
        return days.first(where: { $0 >= today }) ?? days.last ?? today
    }
}

@MainActor final class TVEpisodeReminders: ObservableObject {
    static let shared = TVEpisodeReminders()
    private struct Record: Codable { let episode: String; let title: String; let date: Date }
    @Published private var records: [String: Record] = [:]
    @Published var message: String?
    private var owner = ""
    private let prefix = "torve.tv.episode."
    private func key(_ value: String) -> String { SHA256.hash(data: Data(value.utf8)).map { String(format: "%02x", $0) }.joined() }
    private var storageKey: String { prefix + key(owner) }
    func activate(owner: String) async {
        try? await UNUserNotificationCenter.current().setBadgeCount(0)
        guard self.owner != owner else { return }
        self.owner = owner; records = [:]; message = nil
        if let data = UserDefaults.standard.data(forKey: storageKey), let saved = try? JSONDecoder().decode([String: Record].self, from: data) { records = saved }
        let center = UNUserNotificationCenter.current()
        let pending = await center.pendingNotificationRequests()
        guard self.owner == owner else { return }
        center.removePendingNotificationRequests(withIdentifiers: pending.filter { $0.identifier.hasPrefix(prefix) && !$0.identifier.hasPrefix(prefix + key(owner) + ".") }.map(\.identifier))
        // Other profiles' requests are paused while inactive. Restore this
        // profile's future reminders when returning to it, without prompting.
        records = records.filter { $0.value.date > Date() }
        let settings = await center.notificationSettings()
        guard self.owner == owner else { return }
        if settings.authorizationStatus == .authorized {
            let existing = Set(pending.map(\.identifier))
            for record in records.values.sorted(by: { $0.date < $1.date }).prefix(60) {
                let identifier = prefix + key(owner) + "." + key(record.episode)
                guard !existing.contains(identifier) else { continue }
                let content = UNMutableNotificationContent(); content.badge = 1
                let trigger = UNCalendarNotificationTrigger(dateMatching: Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: record.date), repeats: false)
                do { try await center.add(UNNotificationRequest(identifier: identifier, content: content, trigger: trigger)) }
                catch { if self.owner == owner { records.removeValue(forKey: record.episode) } }
                guard self.owner == owner else { center.removePendingNotificationRequests(withIdentifiers: [identifier]); return }
            }
        }
        save()
    }
    func contains(_ episode: String) -> Bool { records[episode] != nil }
    private func save() { if let data = try? JSONEncoder().encode(records) { UserDefaults.standard.set(data, forKey: storageKey) } }
    func toggle(_ row: TVRow) async {
        let owner = self.owner
        guard !owner.isEmpty, let airDate = TVEpisodeCalendarDates.date(row.airDate), let delivery = TVEpisodeCalendarDates.reminder(after: airDate) else { return }
        let identifier = prefix + key(owner) + "." + key(row.id)
        let center = UNUserNotificationCenter.current()
        if contains(row.id) {
            center.removePendingNotificationRequests(withIdentifiers: [identifier]); records.removeValue(forKey: row.id); save(); message = "Reminder removed."; return
        }
        guard delivery > Date() else { message = "This episode's reminder time has already passed."; return }
        do {
            let allowed = try await center.requestAuthorization(options: [.badge])
            guard self.owner == owner else { return }
            guard allowed else { message = "Enable Torve notifications in Apple TV Settings to receive app-icon badges."; return }
            let pending = await center.pendingNotificationRequests()
            guard self.owner == owner else { return }
            guard pending.count < 60 else { message = "Remove another scheduled reminder before adding more."; return }
            let content = UNMutableNotificationContent(); content.badge = 1
            let trigger = UNCalendarNotificationTrigger(dateMatching: Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: delivery), repeats: false)
            try await center.add(UNNotificationRequest(identifier: identifier, content: content, trigger: trigger))
            guard self.owner == owner else { center.removePendingNotificationRequests(withIdentifiers: [identifier]); return }
            records[row.id] = Record(episode: row.id, title: row.title, date: delivery); save()
            message = "Reminder set for " + delivery.formatted(date: .abbreviated, time: .shortened) + ". Apple TV shows an app-icon badge."
        } catch { message = "The reminder could not be scheduled. Check Apple TV notification settings and try again." }
    }
}

struct TVShowsCalendar: View {
    let rows: [TVRow]
    let focus: FocusState<String?>.Binding
    let mark: (TVRow) -> Void
    let open: (TVRow) -> Void
    @ObservedObject private var reminders = TVEpisodeReminders.shared
    @State private var monthView = false
    @State private var month = Calendar.current.dateInterval(of: .month, for: Date())!.start
    @State private var selected = Calendar.current.startOfDay(for: Date())
    @State private var selectedByUser = false
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var grouped: [(date: Date, rows: [TVRow])] {
        Dictionary(grouping: rows.compactMap { row -> (Date, TVRow)? in
            guard let date = TVEpisodeCalendarDates.date(row.airDate) else { return nil }; return (Calendar.current.startOfDay(for: date), row)
        }, by: { $0.0 }).map { (date: $0.key, rows: $0.value.map { $0.1 }.sorted { $0.title < $1.title }) }.sorted { $0.date < $1.date }
    }
    private func dayTitle(_ date: Date) -> String {
        let day = date.formatted(.dateTime.weekday(.wide).day().month(.wide))
        if Calendar.current.isDateInToday(date) { return "Today · " + day }
        if Calendar.current.isDateInTomorrow(date) { return "Tomorrow · " + day }
        return day
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            HStack(spacing: 20) {
                Button { monthView = false } label: { Label("Agenda", systemImage: "list.bullet").font(TVLayout.compactFont).padding(.horizontal, 16).frame(height: TVLayout.compactHeight) }.buttonStyle(TVCalendarDayStyle(selected: !monthView)).accessibilityIdentifier("calendar.agenda")
                Button { monthView = true } label: { Label("Month", systemImage: "calendar").font(TVLayout.compactFont).padding(.horizontal, 16).frame(height: TVLayout.compactHeight) }.buttonStyle(TVCalendarDayStyle(selected: monthView)).accessibilityIdentifier("calendar.month")
                Spacer()
                if let message = reminders.message {
                    AppleUIText(message).font(AppleTypography.caption).multilineTextAlignment(.trailing).lineLimit(2)
                        .frame(maxWidth: 850, alignment: .trailing).accessibilityIdentifier("calendar.reminderStatus")
                } else {
                    Label("Past week · next 30 days", systemImage: "clock").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                }
            }
            Text("Remind me adds an Apple TV app-icon badge at 9 AM the following day. Exact broadcast times are not supplied for these episodes.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            if monthView {
                HStack(alignment: .top, spacing: 32) {
                    calendarGrid.frame(width: 650)
                    VStack(alignment: .leading, spacing: 12) {
                        Text(dayTitle(selected)).font(AppleTypography.title3)
                        let values = grouped.first { Calendar.current.isDate($0.date, inSameDayAs: selected) }?.rows ?? []
                        if values.isEmpty { Text("No episodes in the loaded schedule for this day.").font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted) }
                        ForEach(values) { episodeRow($0) }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }
            } else {
                if grouped.isEmpty { Text("No episodes scheduled in this calendar window.").font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted) }
                VStack(alignment: .leading, spacing: 20) {
                    ForEach(grouped, id: \.date) { day in
                        VStack(alignment: .leading, spacing: 12) {
                            HStack { Text(dayTitle(day.date)).font(AppleTypography.title3); Spacer(); AppleUIText("\(day.rows.count) episode\(day.rows.count == 1 ? "" : "s")").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted) }
                            Divider().overlay(.white.opacity(0.08))
                            ForEach(day.rows) { episodeRow($0) }
                        }
                    }
                }
            }
        }.buttonStyle(ApplePlayerMenuButtonStyle(compact: true, expanded: false))
            .task(id: owner) { await reminders.activate(owner: owner) }
            .onAppear { alignSelection() }
            .onChange(of: rows.map { $0.id + ":" + ($0.airDate ?? "") }) { _, _ in alignSelection() }
    }
    private func episodeRow(_ row: TVRow) -> some View {
        HStack(alignment: .center, spacing: 12) {
            Button { open(row) } label: {
                HStack(spacing: 16) {
                    AppleCachedImage(url: row.artwork.flatMap(URL.init(string:))) { image in
                        image.resizable().scaledToFit()
                    } placeholder: {
                        RoundedRectangle(cornerRadius: 7).fill(.white.opacity(0.05))
                            .overlay(Image(systemName: "tv").foregroundStyle(AppleAccessTheme.muted))
                    }.frame(width: 72, height: 108).clipShape(RoundedRectangle(cornerRadius: 7))
                    VStack(alignment: .leading, spacing: 6) {
                        Text(row.title).font(AppleTypography.body.weight(.semibold)).lineLimit(2)
                        Text(episodeSubtitle(row)).font(AppleTypography.caption)
                            .foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                        if !row.ratings.isEmpty {
                            AppleRatingRow(values: row.ratings.map { AppleRatingValue(provider: $0.provider, value: $0.value) }, compact: true)
                                .accessibilityIdentifier("yourshows.ratings.\(row.id)")
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right").font(.system(size: 18, weight: .medium))
                        .foregroundStyle(AppleAccessTheme.muted)
                }.padding(8).frame(maxWidth: .infinity, minHeight: 124, alignment: .leading)
            }.buttonStyle(TVRowContentButtonStyle())
                .focused(focus, equals: "row_" + row.id).id("row_" + row.id)
                .accessibilityIdentifier("calendar.episode." + row.id)
            Rectangle().fill(.white.opacity(0.10)).frame(width: 1, height: 104).accessibilityHidden(true)
            VStack(spacing: 10) {
                Button { Task { await reminders.toggle(row) } } label: {
                    AppleUILabel(reminders.contains(row.id) ? "Reminder set" : "Remind me", systemImage: reminders.contains(row.id) ? "bell.badge.fill" : "bell")
                        .font(TVLayout.compactFont).lineLimit(1)
                }
                    .disabled(!reminders.contains(row.id) && (TVEpisodeCalendarDates.date(row.airDate).flatMap { TVEpisodeCalendarDates.reminder(after: $0) } ?? .distantPast) <= Date())
                    .focused(focus, equals: "reminder_" + row.id).accessibilityIdentifier("calendar.reminder." + row.id)
                Button { Task { if reminders.contains(row.id) { await reminders.toggle(row) }; mark(row) } } label: {
                    AppleUILabel(row.watched ? "Watched" : "Mark watched", systemImage: row.watched ? "checkmark.circle.fill" : "checkmark.circle")
                        .font(TVLayout.compactFont).lineLimit(1)
                }
                    .disabled(row.watched || Calendar.current.startOfDay(for: TVEpisodeCalendarDates.date(row.airDate) ?? .distantFuture) > Calendar.current.startOfDay(for: Date()))
                    .focused(focus, equals: "watched_" + row.id).accessibilityIdentifier("calendar.watched." + row.id)
            }.frame(width: 220).buttonStyle(ApplePlayerMenuButtonStyle(compact: true))
        }.padding(12).modifier(AppleGlassSurface(radius: 22, interactive: false))
            .accessibilityElement(children: .contain).accessibilityIdentifier("calendar.row." + row.id)
            .focusSection()
    }
    private func episodeSubtitle(_ row: TVRow) -> String {
        let episode = row.subtitle.components(separatedBy: " · ")
            .filter { $0 != row.airDate && !$0.hasSuffix("episodes left") }.joined(separator: " · ")
        return ([row.year.map(String.init), episode.isEmpty ? nil : episode].compactMap { $0 }).joined(separator: " · ")
    }
    private var calendarGrid: some View {
        VStack(spacing: 14) {
            HStack {
                Button { shiftMonth(-1) } label: { Image(systemName: "chevron.left") }.accessibilityLabel("Previous month")
                Spacer(); Text(month.formatted(.dateTime.month(.wide).year())).font(AppleTypography.title3).accessibilityIdentifier("calendar.monthTitle"); Spacer()
                Button("Today") {
                    selectedByUser = true
                    selected = Calendar.current.startOfDay(for: Date())
                    month = Calendar.current.dateInterval(of: .month, for: selected)?.start ?? month
                }.accessibilityIdentifier("calendar.today")
                Button { shiftMonth(1) } label: { Image(systemName: "chevron.right") }.accessibilityLabel("Next month")
            }
            let calendar = Calendar.current
            let offset = (calendar.component(.weekday, from: month) - calendar.firstWeekday + 7) % 7
            let days = calendar.range(of: .day, in: .month, for: month)?.count ?? 30
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 7), spacing: 8) {
                ForEach(0..<7, id: \.self) { index in Text(calendar.shortWeekdaySymbols[(index + calendar.firstWeekday - 1) % 7]).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted) }
                ForEach(0..<(offset + days), id: \.self) { cell in
                    if cell < offset { Color.clear.frame(height: 58) }
                    else if let date = calendar.date(byAdding: .day, value: cell - offset, to: month) {
                        let count = grouped.first { calendar.isDate($0.date, inSameDayAs: date) }?.rows.count ?? 0
                        Button { selected = date; selectedByUser = true } label: {
                            VStack(spacing: 5) {
                                Text(String(cell - offset + 1)).font(AppleTypography.body.weight(.medium))
                                Group { if count > 0 { AppleUIFormatText("%lld ep", Int64(count)) } else { Text(verbatim: " ") } }.font(.system(size: 15)).foregroundStyle(count > 0 ? AppleAccessTheme.accent : AppleAccessTheme.muted)
                            }.frame(maxWidth: .infinity, minHeight: 58)
                        }.buttonStyle(TVCalendarDayStyle(selected: calendar.isDate(date, inSameDayAs: selected)))
                            .accessibilityLabel(date.formatted(date: .complete, time: .omitted) + ", \(count) episodes")
                    }
                }
            }
        }.padding(20).modifier(AppleGlassSurface(radius: 24, interactive: false))
    }
    private func alignSelection() {
        guard !selectedByUser else { return }
        selected = TVEpisodeCalendarDates.initialDay(in: grouped.map(\.date))
        month = Calendar.current.dateInterval(of: .month, for: selected)?.start ?? month
    }
    private func shiftMonth(_ delta: Int) {
        selectedByUser = true
        month = Calendar.current.date(byAdding: .month, value: delta, to: month) ?? month
        selected = grouped.first(where: { Calendar.current.isDate($0.date, equalTo: month, toGranularity: .month) })?.date ?? month
    }
}

private struct TVCalendarDayStyle: ButtonStyle {
    var selected: Bool
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.modifier(AppleGlassSurface(radius: 16, prominent: selected || focused, active: selected || focused, interactive: false)).focusEffectDisabled()
    }
}
