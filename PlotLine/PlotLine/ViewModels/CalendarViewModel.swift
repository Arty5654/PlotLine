//
//  CalendarViewModel.swift
//  PlotLine
//
//  Created by Alex Younkers on 3/5/25.
//

import SwiftUI
import Combine
import UserNotifications
import GoogleSignIn

class CalendarViewModel: ObservableObject {

    var username: String {
        UserDefaults.standard.string(forKey: "loggedInUsername") ?? "Guest"
    }

    @Published var currentDate: Date = Date()
    @Published var displayMode: DisplayMode = .month
    /// what the calendar shows: each date of a repeating event is its own entry (see Recurrence.swift)
    @Published var events: [Event] = []
    /// the last load of `events` failed, so "nothing today" may not be true
    @Published var eventsLoadFailed = false
    /// `events` has loaded at least once (until then "nothing today" isn't known yet)
    @Published var eventsLoaded = false
    /// events as saved: a repeating event once, by id
    private(set) var seriesById: [String: Event] = [:]

    @Published var selectedDay: Date? = nil
    @Published var navigateToDayView: Date? = nil

    // MARK: - Friend Calendar Overlay
    @Published var accessData: CalendarAccessData = CalendarAccessData()
    @Published var friendCalendars: [String: [Event]] = [:]
    @Published var friendColors: [String: Color] = [:]
    @Published var showFriendOverlays: Bool = true

    // MARK: - Imported calendars
    /// Google Calendar is connected when the calendar permission was granted (signing in to PlotLine
    /// with Google alone doesn't connect it)
    @Published var googleCalendarConnected = false
    @Published var appleCalendarConnected = false

    static func hasCalendarAccess(_ user: GIDGoogleUser?) -> Bool {
        user?.grantedScopes?.contains(GoogleCalendarAPI.calendarScope) == true
    }

    /// Whether this account finished a Google Calendar import (tapped Import). Granting Google
    /// the calendar permission alone doesn't count: someone can sign in, see the preview and cancel.
    static func googleImportFinished(for username: String) -> Bool {
        UserDefaults.standard.bool(forKey: googleImportKey(username))
    }

    static func setGoogleImportFinished(_ finished: Bool, for username: String) {
        if finished {
            UserDefaults.standard.set(true, forKey: googleImportKey(username))
        } else {
            UserDefaults.standard.removeObject(forKey: googleImportKey(username))
        }
    }

    private static func googleImportKey(_ username: String) -> String {
        "googleCalendarImported_\(username.lowercased())"
    }

    private let friendColorPalette: [Color] = [.purple, .orange, .pink, .teal, .indigo, .mint]

    // one entry per event to approve or answer, not one per date of a repeating one
    var pendingEvents: [Event] {
        seriesById.values.filter { $0.status == "pending" }.sorted { $0.startDate < $1.startDate }
    }

    var pendingInviteEvents: [Event] {
        seriesById.values.filter { $0.status == "invite-pending" }.sorted { $0.startDate < $1.startDate }
    }

    /// for repeating events: change or delete one date, or the whole series
    enum RepeatScope { case thisEvent, allEvents }

    enum DisplayMode {
        case month
        case week
    }

    init() {
        appleCalendarConnected = AppleCalendar.isConnected(for: username)
        // nothing loads here: the app starts before it knows who's signed in (see loadForSignedInUser)
    }
    
    // cal nav
    
    func previousMonth() {
        guard let newDate = Calendar.current.date(byAdding: .month, value: -1, to: currentDate) else { return }
        currentDate = newDate
    }
    
    func nextMonth() {
        guard let newDate = Calendar.current.date(byAdding: .month, value: 1, to: currentDate) else { return }
        currentDate = newDate
    }
    
    func previousWeek() {
        guard let newDate = Calendar.current.date(byAdding: .weekOfYear, value: -1, to: currentDate) else { return }
        currentDate = newDate
    }
    
    func nextWeek() {
        guard let newDate = Calendar.current.date(byAdding: .weekOfYear, value: 1, to: currentDate) else { return }
        currentDate = newDate
    }
    
    func showMonthView() {
        displayMode = .month
    }
    
    func showWeekView() {
        displayMode = .week
    }
    
    
    private func firstDayOfMonth(for date: Date) -> Date? {
        let components = Calendar.current.dateComponents([.year, .month], from: date)
        return Calendar.current.date(from: components)
    }
    
    func daysInCurrentMonth() -> [Date] {
        guard let range = Calendar.current.range(of: .day, in: .month, for: currentDate),
              let monthStart = firstDayOfMonth(for: currentDate) else {
            return []
        }
        
        return range.compactMap { day -> Date? in
            Calendar.current.date(byAdding: .day, value: day - 1, to: monthStart)
        }
    }
    
    func eventsOnDay(_ date: Date) -> [Event] {
        let dayStart = Calendar.current.startOfDay(for: date)
        guard let dayEnd = Calendar.current.date(byAdding: .day, value: 1, to: dayStart) else {
            return []
        }
        
        let allEvents = events.filter { event in
            event.startDate < dayEnd && event.endDate >= dayStart
        }
        
        // sort to show:
        // 1. rent and other bills from the budget quiz
        // 2. subscriptions
        // TODO: 3. goals
        // 4. all others
        let sortedEvents = allEvents.sorted { a, b in
            func priority(for event: Event) -> Int {
                if event.eventType == "rent" || event.eventType == "bill" {
                    return 0
                } else if event.eventType.hasPrefix("subscription") {
                    return 1
                } else if event.eventType.hasPrefix("goal"){
                    return 2
                } else {
                    return 3
                }
            }

                return priority(for: a) < priority(for: b)
        }

        return sortedEvents
    }
    
    private func startOfDay(for date: Date) -> Date {
        Calendar.current.startOfDay(for: date)
    }
    
    func hasEvent(on day: Date) -> Bool {
        events.contains { event in
            day >= startOfDay(for: event.startDate) &&
            day <= startOfDay(for: event.endDate)
        }
    }
    
    
    /// Everything the calendar shows, once someone is fully signed in. Used to run when the app started,
    /// before sign-in was settled: after a reinstall that asked for "Guest"'s calendar and showed
    /// "Couldn't load your calendar" with nothing loaded until the next launch.
    @MainActor
    func loadForSignedInUser() {
        appleCalendarConnected = AppleCalendar.isConnected(for: username)
        Task {
            await reloadEvents()
            fetchAccessData()
            fetchFriendCalendars()
            syncGoogleCalendarIfConnected()
            syncAppleCalendarIfConnected()
        }
    }

    // fetch all for username; quiet for refreshes the person didn't ask for (e.g. reopening the app)
    @MainActor
    func fetchEvents(quiet: Bool = false) {
        Task { await reloadEvents(quiet: quiet) }
    }

    /// the same load, for callers that need the events before continuing
    @MainActor
    func reloadEvents(quiet: Bool = false) async {
        do {
            let fetched = try await CalendarAPI.getEvents(username: username)
            let expanded = expandRecurringEvents(fetched)
            
            self.events = expanded
            self.eventsLoadFailed = false
            self.eventsLoaded = true
            
            print("Fetched \(fetched.count) event(s) for user: \(username) and there are \(expanded.count) including recurrences")
        } catch {
            if !AppBanner.isCancellation(error) { eventsLoadFailed = true }
            if quiet {
                print("Error fetching events: \(error)")
            } else {
                AppBanner.report("load your calendar", error, retry: { [weak self] in self?.fetchEvents() })
            }
        }
    }
    
    // create new and store in backend
    @MainActor
    func createEvent(id: String = UUID().uuidString, title: String, description: String,
                     startDate: Date, endDate: Date, eventType: String, recurrence: String,
                     invitedFriends: [String], friendsCanSee: Bool = true,
                     publishToCalendars: [String] = [], location: String? = nil, recurrenceEnd: String? = nil,
                     reminders: Set<TimeInterval> = []) {
        EventReminders.set(reminders, forKey: id)
        Task {
            do {
                let newEvent = Event(
                    id: id,
                    title: title,
                    description: description,
                    startDate: startDate,
                    endDate: endDate,
                    eventType: eventType,
                    recurrence: recurrence,
                    invitedFriends: invitedFriends,
                    friendsCanSee: friendsCanSee,
                    location: location,
                    recurrenceEnd: recurrenceEnd
                )
                let saved = try await CalendarAPI.createEvent(newEvent, username: username)
                events.append(saved)
                print("Created new event: \(saved.title)")

                // Publish to selected friend calendars (they have given us "add" access)
                for friend in publishToCalendars {
                    let publishEvent = Event(
                        id: id,  // same ID so deduplication works in the overlay
                        title: title,
                        description: description,
                        startDate: startDate,
                        endDate: endDate,
                        eventType: eventType,
                        recurrence: recurrence,
                        invitedFriends: [],
                        friendsCanSee: friendsCanSee,
                        addedBy: username,
                        status: "pending",
                        location: location,
                        recurrenceEnd: recurrenceEnd
                    )
                    do {
                        _ = try await CalendarAPI.createEvent(publishEvent, username: friend.lowercased())
                        print("Published event to \(friend)'s calendar")
                    } catch {
                        AppBanner.report("add the event to \(friend)'s calendar", error)
                    }
                }

                fetchEvents()
            } catch {
                // the sheet has closed; Try again sends exactly what was typed
                AppBanner.report("save your event", error, retry: { [weak self] in
                    self?.createEvent(id: id, title: title, description: description, startDate: startDate, endDate: endDate,
                                      eventType: eventType, recurrence: recurrence, invitedFriends: invitedFriends,
                                      friendsCanSee: friendsCanSee, publishToCalendars: publishToCalendars,
                                      location: location, recurrenceEnd: recurrenceEnd, reminders: reminders)
                })
            }
        }
    }
    
    // overwrite on backend
    @MainActor
    func updateEvent(event: Event) {
        Task {
            do {
                let updated = try await CalendarAPI.updateEvent(event, username: username)
                if let index = events.firstIndex(where: { $0.id == event.id }) {
                    events[index] = updated
                }
                print("Updated event: \(updated.title)")
                
                // Update reminders if user switches the date to invest
                if updated.eventType == "investment" {
                    scheduleInvestmentNotification(for: updated.startDate)
                }
            } catch {
                AppBanner.report("save your changes to the event", error, retry: { [weak self] in self?.updateEvent(event: event) })
            }
            await reloadEvents(quiet: true) // repeating events are laid out again from the saved series
        }
    }
    
    /// Deletes a saved event (every date of it, if it repeats) and its reminders.
    @MainActor
    func deleteEvent(_ eventID: String) {
        EventReminders.cancel(eventId: eventID, series: true) // a deleted event kept sending its reminders
        // dates changed on their own go too (the server deletes them with the series)
        for detached in events where detached.detachedFrom == eventID { EventReminders.cancel(eventId: detached.id) }
        events.removeAll { $0.seriesKey == eventID || $0.detachedFrom == eventID }
        Task {
            do {
                try await CalendarAPI.deleteEvent(eventID, username: username)
            } catch {
                AppBanner.report("delete the event", error, retry: { [weak self] in self?.deleteEvent(eventID) })
            }
            await reloadEvents(quiet: true)
        }
    }

    /// Deletes one date of a repeating event (`.thisEvent`) or the whole event.
    @MainActor
    func delete(_ event: Event, scope: RepeatScope = .allEvents) {
        guard scope == .thisEvent, event.isRepeating, var series = seriesById[event.seriesKey] else {
            deleteEvent(event.seriesKey)
            return
        }
        let day = Recurrence.dayKey(event.occurrenceStart ?? event.startDate)
        if !series.excludedDates.contains(day) { series.excludedDates.append(day) }
        EventReminders.cancel(eventId: event.id)
        events.removeAll { $0.id == event.id }
        updateEvent(event: series)
    }

    /// Saves an edit. For a date of a repeating event, `.thisEvent` takes that date out of the series
    /// and makes it a one-off event with the changes; `.allEvents` changes the series (a new time or
    /// day moves every date by the same amount).
    /// `reminders`: chosen in the editor (nil: unchanged, e.g. a move)
    @MainActor
    func saveEdit(original: Event, edited: Event, scope: RepeatScope, reminders: Set<TimeInterval>? = nil) {
        if let reminders, scope == .allEvents || !original.isRepeating {
            EventReminders.set(reminders, for: original) // a repeating event: every date
        }
        guard original.isRepeating, let series = seriesById[original.seriesKey] else {
            var updated = edited
            updated.id = original.seriesKey
            updated.seriesId = nil
            updated.occurrenceStart = nil
            updateEvent(event: updated)
            return
        }
        let occurrenceStart = original.occurrenceStart ?? original.startDate

        switch scope {
        case .thisEvent:
            var updatedSeries = series
            let day = Recurrence.dayKey(occurrenceStart)
            if !updatedSeries.excludedDates.contains(day) { updatedSeries.excludedDates.append(day) }

            var single = edited
            single.id = UUID().uuidString
            single.recurrence = "none"
            single.recurrenceRule = nil
            single.recurrenceEnd = nil
            single.excludedDates = []
            single.seriesId = nil
            single.occurrenceStart = nil
            single.detachedFrom = series.id // so "Delete All Events" deletes it too
            // the new one-off event gets the reminders picked for it (or the series' ones)
            EventReminders.set(reminders ?? EventReminders.saved(for: original), forKey: single.id)
            EventReminders.cancel(eventId: original.id)
            Task {
                do {
                    _ = try await CalendarAPI.updateEvent(updatedSeries, username: username)
                    _ = try await CalendarAPI.createEvent(single, username: username)
                } catch {
                    AppBanner.report("save your changes to the event", error, retry: { [weak self] in
                        self?.saveEdit(original: original, edited: edited, scope: scope, reminders: reminders)
                    })
                }
                await reloadEvents(quiet: true)
            }

        case .allEvents:
            updateEvent(event: Self.seriesAfterEdit(series: series, occurrenceStart: occurrenceStart, edited: edited))
        }
    }

    /// The series after one of its dates (`occurrenceStart`) was edited "for all events".
    static func seriesAfterEdit(series: Event, occurrenceStart: Date, edited: Event) -> Event {
        var updated = edited
        updated.id = series.id
        updated.seriesId = nil
        updated.occurrenceStart = nil
        let duration = edited.endDate.timeIntervalSince(edited.startDate)
        if edited.repeatRule == nil {
            // no longer repeats: it stays on the date that was being edited
            updated.startDate = edited.startDate
            updated.excludedDates = []
        } else {
            // a new time (or day) moves every date by the same amount
            updated.startDate = series.startDate.addingTimeInterval(edited.startDate.timeIntervalSince(occurrenceStart))
            let sameRepeat = edited.recurrence == series.recurrence && edited.recurrenceRule == series.recurrenceRule
                && edited.recurrenceEnd == series.recurrenceEnd
            // dates taken out stay out, unless the dates themselves changed
            updated.excludedDates = sameRepeat && updated.startDate == series.startDate ? series.excludedDates : []
        }
        updated.endDate = updated.startDate.addingTimeInterval(duration)
        return updated
    }

    /// A copy of an event on another day (a repeating one keeps repeating from there).
    @MainActor
    func duplicate(_ event: Event, start: Date) {
        var copy = seriesById[event.seriesKey] ?? event
        copy.id = UUID().uuidString
        copy.endDate = start.addingTimeInterval(event.endDate.timeIntervalSince(event.startDate))
        copy.startDate = start
        copy.excludedDates = []
        copy.seriesId = nil
        copy.occurrenceStart = nil
        copy.detachedFrom = nil // a copy is its own event
        copy.invitedFriends = []
        copy.inviteStatuses = [:]
        copy.status = "approved"
        copy.addedBy = nil
        if copy.importedFrom != nil { copy.id = UUID().uuidString } // the copy is a PlotLine event
        Task {
            do {
                _ = try await CalendarAPI.createEvent(copy, username: username)
                AppBanner.confirm("Duplicated \"\(event.title)\" to \(start.formatted(.dateTime.month(.abbreviated).day()))")
            } catch {
                AppBanner.report("duplicate the event", error, retry: { [weak self] in self?.duplicate(event, start: start) })
            }
            await reloadEvents(quiet: true)
        }
    }
    
    @MainActor
    func deleteEventByType(_ type: String) {
        Task {
            do {
                try await CalendarAPI.deleteEventByType(type, username: username)
                
                // remove the event locally
                events.removeAll { $0.eventType == type }
                print("Deleted event with type: \(type)")
            } catch {
                AppBanner.report("remove those calendar events", error, retry: { [weak self] in self?.deleteEventByType(type) })
            }
        }
    }
    
    /// how far the calendar lays out repeating events
    static func repeatWindow(now: Date = Date()) -> (from: Date, to: Date) {
        let cal = Calendar.current
        return (cal.date(byAdding: .year, value: -2, to: now)!, cal.date(byAdding: .year, value: 1, to: now)!)
    }

    @MainActor
    private func expandRecurringEvents(_ masterEvents: [Event]) -> [Event] {
        seriesById = Dictionary(masterEvents.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let window = Self.repeatWindow()
        let expanded = masterEvents.flatMap { $0.occurrences(from: window.from, to: window.to) }
        // reminders for events that are gone (deleted here, on another phone, or in Apple/Google) stop
        EventReminders.sync(ownEvents: expanded, friendEvents: friendCalendars)
        return expanded
    }

    // MARK: - Calendar Access

    func fetchAccessData() {
        Task {
            do {
                let data = try await CalendarAccessAPI.getAccessData(username: username)
                await MainActor.run { self.accessData = data }
            } catch {
                AppBanner.report("load calendar sharing", error, retry: { [weak self] in self?.fetchAccessData() })
            }
        }
    }

    private var friendCalendarsTask: Task<Void, Never>?

    func fetchFriendCalendars() {
        // only the newest load counts (several can start at once, e.g. after accepting an invite)
        friendCalendarsTask?.cancel()
        let username = self.username
        friendCalendarsTask = Task {
            do {
                let friendList = try await FriendsAPI.fetchFriendList(username: username)
                // load every friend's shared events at once, then apply them in one step on the main actor
                let loaded = await withTaskGroup(of: (String, [Event]?).self) { group in
                    for friend in friendList.friends {
                        group.addTask {
                            (friend, try? await CalendarAccessAPI.getSharedEvents(owner: friend, requester: username))
                        }
                    }
                    var results: [String: [Event]] = [:]
                    for await (friend, events) in group {
                        if let events, !events.isEmpty { results[friend] = events }
                    }
                    return results
                }
                guard !Task.isCancelled else { return }
                await MainActor.run { self.applyFriendCalendars(loaded) }
            } catch {
                if !Task.isCancelled {
                    AppBanner.report("load your friends' calendars", error, retry: { [weak self] in self?.fetchFriendCalendars() })
                }
            }
        }
    }

    // friends keep their color; new ones get the next unused palette color, in name order
    @MainActor
    private func applyFriendCalendars(_ calendars: [String: [Event]]) {
        var colors = friendColors.filter { calendars.keys.contains($0.key) }
        var next = colors.count
        for friend in calendars.keys.sorted() where colors[friend] == nil {
            colors[friend] = friendColorPalette[next % friendColorPalette.count]
            next += 1
        }
        let window = Self.repeatWindow()
        friendCalendars = calendars.mapValues { events in events.flatMap { $0.occurrences(from: window.from, to: window.to) } }
        friendColors = colors
        EventReminders.sync(ownEvents: events, friendEvents: friendCalendars) // reminders on friends' events
    }

    func sendCalendarInvite(to friend: String, level: String, requireApproval: Bool) {
        Task {
            do {
                _ = try await CalendarAccessAPI.sendInvite(from: username, to: friend, level: level, requireApproval: requireApproval)
                fetchAccessData()
            } catch {
                AppBanner.report("send the calendar invite", error, retry: { [weak self] in
                    self?.sendCalendarInvite(to: friend, level: level, requireApproval: requireApproval)
                })
            }
        }
    }

    func respondToCalendarInvite(inviteId: String, accept: Bool) {
        Task {
            do {
                try await CalendarAccessAPI.respondToInvite(recipient: username, inviteId: inviteId, accept: accept)
                fetchAccessData()
                fetchFriendCalendars()
            } catch {
                AppBanner.report(accept ? "accept the calendar invite" : "decline the calendar invite", error, retry: { [weak self] in
                    self?.respondToCalendarInvite(inviteId: inviteId, accept: accept)
                })
            }
        }
    }

    @MainActor
    func approveCalendarEvent(eventId: String) {
        Task {
            do {
                try await CalendarAccessAPI.approveEvent(owner: username, eventId: eventId)
                fetchEvents()
            } catch {
                AppBanner.report("approve the event", error, retry: { [weak self] in self?.approveCalendarEvent(eventId: eventId) })
            }
        }
    }

    @MainActor
    func rejectCalendarEvent(eventId: String) {
        Task {
            do {
                try await CalendarAccessAPI.rejectEvent(owner: username, eventId: eventId)
                fetchEvents()
            } catch {
                AppBanner.report("decline the event", error, retry: { [weak self] in self?.rejectCalendarEvent(eventId: eventId) })
            }
        }
    }

    @MainActor
    func respondToEventInvite(eventId: String, accept: Bool) {
        Task {
            do {
                try await CalendarAPI.respondToEventInvite(username: username, eventId: eventId, accept: accept)
                fetchEvents()
            } catch {
                AppBanner.report(accept ? "accept the invite" : "decline the invite", error, retry: { [weak self] in
                    self?.respondToEventInvite(eventId: eventId, accept: accept)
                })
            }
        }
    }

    func revokeCalendarAccess(from friend: String, keepEvents: Bool) {
        Task {
            do {
                try await CalendarAccessAPI.revokeAccess(owner: username, friend: friend, keepEvents: keepEvents)
                fetchAccessData()
                fetchFriendCalendars()
            } catch {
                AppBanner.report("stop sharing your calendar", error, retry: { [weak self] in
                    self?.revokeCalendarAccess(from: friend, keepEvents: keepEvents)
                })
            }
        }
    }

    func friendEventsOnDay(_ date: Date) -> [(event: Event, friend: String, color: Color)] {
        guard showFriendOverlays else { return [] }
        let dayStart = Calendar.current.startOfDay(for: date)
        let dayEnd = Calendar.current.date(byAdding: .day, value: 1, to: dayStart)!
        let ownIds = Set(events.map { $0.id })
        return friendCalendars.flatMap { (friend, evts) in
            evts.filter { $0.startDate < dayEnd && $0.endDate >= dayStart && !ownIds.contains($0.id) }
                .map { (event: $0, friend: friend, color: friendColors[friend] ?? .purple) }
        }
    }

    func addMonthlyInvestmentReminder(dayOfMonth: Int = 1) {
        let calendar = Calendar.current
        let today = Date()

        var components = calendar.dateComponents([.year, .month], from: today)
        components.day = dayOfMonth

        guard let investmentDate = calendar.date(from: components) else { return }

        Task {
            await createEvent(
                title: "Invest in Portfolio",
                description: "Time to invest in your stock portfolio!",
                startDate: investmentDate,
                endDate: investmentDate,
                eventType: "investment",
                recurrence: "monthly",
                invitedFriends: []
            )
        }

        scheduleInvestmentNotification(for: investmentDate)
    }
    
    func scheduleInvestmentNotification(for date: Date) {
        print("Inside notification for investing")
        
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: ["investment-reminder"])
        
        let content = UNMutableNotificationContent()
        content.title = "Time to Invest!"
        content.body = "Don't forget to contribute to your portfolio today!"
        content.sound = .default

        let now = Date()
        let calendar = Calendar.current
        let triggerDate = calendar.dateComponents([.year, .month, .day], from: date)

        if calendar.isDate(date, inSameDayAs: now) {
            // If it's today, fire in 5 seconds
            let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 5, repeats: false)
            let request = UNNotificationRequest(identifier: "investment-reminder", content: content, trigger: trigger)
            
            UNUserNotificationCenter.current().add(request) { error in
                if let error = error {
                    print("Notification error: \(error.localizedDescription)")
                } else {
                    print("Investment notification scheduled for today (5s delay)")
                }
            }

        } else {
            // Future calendar-based notification
            let trigger = UNCalendarNotificationTrigger(dateMatching: triggerDate, repeats: false)
            let request = UNNotificationRequest(identifier: "investment-reminder", content: content, trigger: trigger)
            
            UNUserNotificationCenter.current().add(request) { error in
                if let error = error {
                    print("Notification error: \(error.localizedDescription)")
                } else {
                    print("Investment notification scheduled for future date")
                }
            }
        }
    }

    // MARK: - Google Calendar Sync

    // Called on app launch — silently restores session and syncs if connected
    func syncGoogleCalendarIfConnected() {
        Task {
            await withCheckedContinuation { (c: CheckedContinuation<Void, Never>) in
                GIDSignIn.sharedInstance.restorePreviousSignIn { _, _ in c.resume() }
            }
            // signed in to PlotLine with Google but never connected the calendar: don't ask for it now.
            // Granted the permission but cancelled before importing: don't import it behind their back.
            let user = username
            var imported = Self.googleImportFinished(for: user)
            if !imported && events.contains(where: { $0.id.hasPrefix("gcal_") }) {
                // imported before this was remembered on the phone
                imported = true
                Self.setGoogleImportFinished(true, for: user)
            }
            let connected = imported && Self.hasCalendarAccess(GIDSignIn.sharedInstance.currentUser)
            await MainActor.run { googleCalendarConnected = connected }
            guard connected else { return }
            await syncGoogleCalendar(quiet: true)
        }
    }

    // Fetches Google Calendar events and batch-syncs them in a single backend call
    @MainActor
    func syncGoogleCalendar(quiet: Bool = false) async {
        do {
            let token = try await GoogleCalendarAPI.requestCalendarAccess()
            let window = ImportedSeries.window()
            let gcalPlotlineEvents = try await GoogleCalendarAPI.plotLineEvents(accessToken: token, from: window.from, to: window.to)

            let allEvents = try await CalendarAPI.batchSyncGcal(gcalPlotlineEvents, username: username)
            self.events = expandRecurringEvents(allEvents)
            googleCalendarConnected = true
        } catch {
            if quiet {
                print("Google Calendar sync skipped: \(error.localizedDescription)")
            } else {
                AppBanner.report("import your Google Calendar", error)
            }
        }
    }

    // Signs out and deletes all imported Google Calendar events
    @MainActor
    func disconnectGoogleCalendar() {
        GIDSignIn.sharedInstance.signOut()
        googleCalendarConnected = false
        Self.setGoogleImportFinished(false, for: username)
        events.removeAll { $0.id.hasPrefix("gcal_") }
        let user = username
        Task {
            do {
                // one request removes every imported Google event (it was one request per event)
                let remaining = try await CalendarAPI.batchSyncGcal([], username: user)
                self.events = expandRecurringEvents(remaining)
            } catch {
                AppBanner.report("remove your Google Calendar events", error)
                fetchEvents()
            }
        }
    }


    // MARK: - Apple Calendar Sync

    // what was last sent, so coming back to the app doesn't re-upload an unchanged calendar
    private var lastAppleSync: (username: String, signature: Int)?

    // On launch and each time the app comes back to the front (they may have just added
    // something in Calendar). Reading the phone's calendar is instant; the upload is skipped
    // when nothing changed.
    @MainActor
    func syncAppleCalendarIfConnected() {
        guard AppleCalendar.isConnected(for: username) else { return }
        Task { await syncAppleCalendar(quiet: true) }
    }

    @MainActor
    func syncAppleCalendar(quiet: Bool = false) async {
        let user = username
        let appleEvents = AppleCalendar.events(for: user)
        let signature = Self.signature(of: appleEvents)
        if quiet, let last = lastAppleSync, last.username == user, last.signature == signature { return }
        do {
            let allEvents = try await CalendarAPI.batchSyncApple(appleEvents, username: user)
            lastAppleSync = (user, signature)
            self.events = expandRecurringEvents(allEvents)
            appleCalendarConnected = AppleCalendar.isConnected(for: user)
        } catch {
            if quiet {
                print("Apple Calendar sync skipped: \(error.localizedDescription)")
            } else {
                AppBanner.report("import your Apple Calendar", error)
            }
        }
    }

    // Forgets the chosen calendars and removes the imported events (one request)
    @MainActor
    func disconnectAppleCalendar() {
        let user = username
        AppleCalendar.setSelectedCalendarIDs([], for: user)
        appleCalendarConnected = false
        lastAppleSync = nil
        events.removeAll { $0.id.hasPrefix(AppleCalendar.idPrefix) }
        Task {
            do {
                _ = try await CalendarAPI.batchSyncApple([], username: user)
            } catch {
                AppBanner.report("remove your Apple Calendar events", error)
                fetchEvents()
            }
        }
    }

    private static func signature(of events: [Event]) -> Int {
        var hasher = Hasher()
        for e in events {
            hasher.combine(e.id)
            hasher.combine(e.title)
            hasher.combine(e.description)
            hasher.combine(e.startDate)
            hasher.combine(e.endDate)
            hasher.combine(e.location)
            hasher.combine(e.recurrenceRule)
            hasher.combine(e.excludedDates)
        }
        return hasher.finalize()
    }
}
