//
//  RepeatScopeDialog.swift
//  PlotLine
//
//  "This is a repeating event. Delete This Event Only / Delete All Events"
//

import SwiftUI

/// an action on an event waiting for the answer "this date, or every date?"
/// (for an event that doesn't repeat, just "are you sure?")
struct RepeatChoice: Identifiable {
    let id = UUID()
    let verb: String          // "Delete"
    let destructive: Bool
    var repeating: Bool = true
    var eventTitle: String = ""
    let perform: (CalendarViewModel.RepeatScope) -> Void

    /// the dialog's title: which date(s) for a repeating event, otherwise which event
    var dialogTitle: String {
        if repeating { return "This is a repeating event." }
        let name = eventTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty ? "\(verb) this event?" : "\(verb) \u{201C}\(name)\u{201D}?"
    }
}

extension View {
    /// asks whether `choice` is for this date of a repeating event or all of them
    func repeatScopeDialog(_ choice: Binding<RepeatChoice?>) -> some View {
        confirmationDialog(choice.wrappedValue?.dialogTitle ?? "",
                           isPresented: Binding(get: { choice.wrappedValue != nil },
                                                set: { if !$0 { choice.wrappedValue = nil } }),
                           titleVisibility: .visible,
                           presenting: choice.wrappedValue) { c in
            if c.repeating {
                Button("\(c.verb) This Event Only", role: c.destructive ? .destructive : nil) { c.perform(.thisEvent) }
                Button("\(c.verb) All Events", role: c.destructive ? .destructive : nil) { c.perform(.allEvents) }
            } else {
                Button("\(c.verb) Event", role: c.destructive ? .destructive : nil) { c.perform(.allEvents) }
            }
            Button("Cancel", role: .cancel) {}
        } message: { c in
            if !c.repeating && c.destructive { Text("This can\u{2019}t be undone.") }
        }
    }
}

extension CalendarViewModel {
    /// Delete, always asking first: which dates for a repeating event, otherwise just to confirm.
    /// Imported events are deleted in Apple/Google Calendar.
    @MainActor
    func requestDelete(_ event: Event, ask: (RepeatChoice) -> Void) {
        guard event.importedFrom == nil else { return }
        if event.isRepeating {
            ask(RepeatChoice(verb: "Delete", destructive: true, eventTitle: event.title) { [weak self] scope in
                self?.delete(event, scope: scope)
            })
        } else {
            ask(RepeatChoice(verb: "Delete", destructive: true, repeating: false, eventTitle: event.title) { [weak self] _ in
                self?.delete(event)
            })
        }
    }

    /// Moves one date to another day, keeping its time. For a repeating event only that date moves.
    @MainActor
    func move(_ event: Event, to newDate: Date) {
        let cal = Calendar.current
        let time = cal.dateComponents([.hour, .minute], from: event.startDate)
        var day = cal.dateComponents([.year, .month, .day], from: newDate)
        day.hour = time.hour
        day.minute = time.minute
        guard let newStart = cal.date(from: day) else { return }
        var moved = event
        moved.startDate = newStart
        moved.endDate = newStart.addingTimeInterval(event.endDate.timeIntervalSince(event.startDate))
        saveEdit(original: event, edited: moved, scope: .thisEvent)
    }

    /// Duplicates onto another day, keeping the time.
    @MainActor
    func duplicate(_ event: Event, to newDate: Date) {
        let cal = Calendar.current
        let time = cal.dateComponents([.hour, .minute], from: event.startDate)
        var day = cal.dateComponents([.year, .month, .day], from: newDate)
        day.hour = time.hour
        day.minute = time.minute
        guard let newStart = cal.date(from: day) else { return }
        duplicate(event, start: newStart)
    }
}
