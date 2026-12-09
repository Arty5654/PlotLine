//
//  DietaryPreferencesView.swift
//  PlotLine
//

import SwiftUI

private struct DietaryRow: View {
    let icon: String
    let label: String
    let color: Color
    let isEditing: Bool
    @Binding var value: Bool

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .foregroundColor(color)
                .frame(width: 28)

            Text(label)

            Spacer()

            if isEditing {
                Toggle("", isOn: $value)
                    .labelsHidden()
            } else {
                Text(value ? "Yes" : "No")
                    .font(.subheadline)
                    .foregroundColor(value ? color : .secondary)
                    .fontWeight(value ? .semibold : .regular)
            }
        }
    }
}

struct DietaryPreferencesView: View {
    @Binding var dietaryRestrictions: DietaryRestrictions?
    var onClose: () -> Void

    @State private var isEditing = false
    @State private var isSaving = false
    @State private var confirmDiscard = false

    // Local editable copy
    @State private var lactoseIntolerant = false
    @State private var vegetarian = false
    @State private var vegan = false
    @State private var glutenFree = false
    @State private var kosher = false
    @State private var dairyFree = false
    @State private var nutFree = false

    var body: some View {
        Form {
                // while editing, the chips go below the toggles: above them, each new
                // line of chips pushed the toggles down mid-tap
                if !isEditing { activeSection }

                Section {
                    DietaryRow(icon: "drop.fill",        label: "Lactose Free",        color: .blue,   isEditing: isEditing, value: ruled(.lactoseFree))
                    DietaryRow(icon: "leaf.fill",        label: "Vegetarian",          color: .green,  isEditing: isEditing, value: ruled(.vegetarian))
                    DietaryRow(icon: "leaf.circle.fill", label: "Vegan",               color: .green,  isEditing: isEditing, value: ruled(.vegan))
                    DietaryRow(icon: "laurel.leading",   label: "Gluten Free",         color: .orange, isEditing: isEditing, value: $glutenFree)
                    DietaryRow(icon: "checkmark.seal.fill", label: "Kosher",              color: .purple, isEditing: isEditing, value: $kosher)
                    DietaryRow(icon: "cup.and.saucer.fill", label: "Dairy Free",       color: .cyan,   isEditing: isEditing, value: ruled(.dairyFree))
                    DietaryRow(icon: "exclamationmark.triangle.fill", label: "Nut Free", color: .red,  isEditing: isEditing, value: $nutFree)
                } header: {
                    Text("Preferences")
                } footer: {
                    if isEditing {
                        Text("Vegan includes Vegetarian and Dairy Free, and Dairy Free includes Lactose Free.")
                    }
                }

                if isEditing { activeSection }
            }
            .navigationTitle("Dietary Preferences")
            .navigationBarTitleDisplayMode(.inline)
            // while editing, Cancel replaces Back so unsaved toggles aren't lost by accident
            .navigationBarBackButtonHidden(isEditing)
            .toolbar {
                if isEditing {
                    ToolbarItem(placement: .navigationBarLeading) {
                        Button("Cancel") {
                            if hasChanges { confirmDiscard = true } else { cancelEditing() }
                        }
                    }
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    if isSaving {
                        ProgressView()
                    } else {
                        Button(isEditing ? "Save" : "Edit") {
                            if isEditing {
                                commitChanges()
                                Task { await updatePreferencesInBackend() }
                            } else {
                                startEditing()
                            }
                            isEditing.toggle()
                        }
                        .fontWeight(.semibold)
                    }
                }
            }
            .confirmationDialog("Discard your changes?", isPresented: $confirmDiscard, titleVisibility: .visible) {
                Button("Discard Changes", role: .destructive) { cancelEditing() }
                Button("Keep Editing", role: .cancel) {}
            }
            .onAppear { loadFromBinding() }
    }

    // MARK: - Active Badges

    private var activeSection: some View {
        Section {
            activeBadges
        } header: {
            Text("Active Restrictions")
        }
    }

    @ViewBuilder
    private var activeBadges: some View {
        let active = activeList
        if active.isEmpty {
            Text("None set")
                .foregroundColor(.secondary)
                .font(.subheadline)
        } else {
            // chips wrap onto the next line (a sideways scroll cut the 4th one off at the edge)
            ChipFlow(spacing: 8) {
                ForEach(active, id: \.label) { item in
                    // not a Label: in a List it gives the icon a wide column, leaving a gap before the text
                    HStack(spacing: 4) {
                        Image(systemName: item.icon)
                        Text(item.label)
                    }
                        .font(.caption.bold())
                        .lineLimit(1)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(item.color.opacity(0.15))
                        .foregroundColor(item.color)
                        .clipShape(Capsule())
                }
            }
            .padding(.vertical, 4)
        }
    }

    private struct ActiveItem { let label: String; let icon: String; let color: Color }

    private var activeList: [ActiveItem] {
        var list: [ActiveItem] = []
        if lactoseIntolerant { list.append(.init(label: "Lactose Free",  icon: "drop.fill",        color: .blue))   }
        if vegetarian        { list.append(.init(label: "Vegetarian",    icon: "leaf.fill",        color: .green))  }
        if vegan             { list.append(.init(label: "Vegan",         icon: "leaf.circle.fill", color: .green))  }
        if glutenFree        { list.append(.init(label: "Gluten Free",   icon: "laurel.leading",        color: .orange)) }
        if kosher            { list.append(.init(label: "Kosher",        icon: "checkmark.seal.fill",        color: .purple)) }
        if dairyFree         { list.append(.init(label: "Dairy Free",    icon: "cup.and.saucer.fill", color: .cyan)) }
        if nutFree           { list.append(.init(label: "Nut Free",      icon: "exclamationmark.triangle.fill", color: .red)) }
        return list
    }

    // MARK: - Preferences that include others (DietaryRules)

    private func ruled(_ choice: DietaryRules.Choice) -> Binding<Bool> {
        Binding(
            get: {
                switch choice {
                case .lactoseFree: return lactoseIntolerant
                case .vegetarian:  return vegetarian
                case .vegan:       return vegan
                case .dairyFree:   return dairyFree
                }
            },
            set: { on in
                let now = DietaryRules.Flags(lactoseFree: lactoseIntolerant, vegetarian: vegetarian, vegan: vegan, dairyFree: dairyFree)
                let next = DietaryRules.set(choice, to: on, in: now)
                lactoseIntolerant = next.lactoseFree
                vegetarian = next.vegetarian
                vegan = next.vegan
                dairyFree = next.dairyFree
            }
        )
    }

    // MARK: - Sync helpers

    private func loadFromBinding() {
        lactoseIntolerant = dietaryRestrictions?.lactoseIntolerant ?? false
        vegetarian        = dietaryRestrictions?.vegetarian        ?? false
        vegan             = dietaryRestrictions?.vegan             ?? false
        glutenFree        = dietaryRestrictions?.glutenFree        ?? false
        kosher            = dietaryRestrictions?.kosher            ?? false
        dairyFree         = dietaryRestrictions?.dairyFree         ?? false
        nutFree           = dietaryRestrictions?.nutFree           ?? false
    }

    private func startEditing() {
        loadFromBinding()
    }

    private func cancelEditing() {
        loadFromBinding()
        isEditing = false
    }

    private var hasChanges: Bool {
        let saved = dietaryRestrictions
        return lactoseIntolerant != (saved?.lactoseIntolerant ?? false)
            || vegetarian != (saved?.vegetarian ?? false)
            || vegan != (saved?.vegan ?? false)
            || glutenFree != (saved?.glutenFree ?? false)
            || kosher != (saved?.kosher ?? false)
            || dairyFree != (saved?.dairyFree ?? false)
            || nutFree != (saved?.nutFree ?? false)
    }

    private func commitChanges() {
        dietaryRestrictions?.lactoseIntolerant = lactoseIntolerant
        dietaryRestrictions?.vegetarian        = vegetarian
        dietaryRestrictions?.vegan             = vegan
        dietaryRestrictions?.glutenFree        = glutenFree
        dietaryRestrictions?.kosher            = kosher
        dietaryRestrictions?.dairyFree         = dairyFree
        dietaryRestrictions?.nutFree           = nutFree
    }

    // MARK: - API

    func updatePreferencesInBackend() async {
        guard let restrictions = dietaryRestrictions else { return }
        await MainActor.run { isSaving = true }
        DietaryRestrictionsAPI.shared.updateDietaryRestrictions(
            username: restrictions.username,
            dietaryRestrictions: restrictions
        ) { result in
            DispatchQueue.main.async { isSaving = false }
        }
    }
}

/// Lays chips out left to right and starts a new line when the next one wouldn't fit.
struct ChipFlow: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let sizes: [CGSize] = subviews.map { $0.sizeThatFits(.unspecified) }
        let rows = Self.rows(widths: sizes.map(\.width), maxWidth: proposal.width ?? .infinity, spacing: spacing)
        var height: CGFloat = 0
        var width: CGFloat = 0
        for (n, row) in rows.enumerated() {
            var rowHeight: CGFloat = 0
            var rowWidth: CGFloat = 0
            for i in row {
                rowHeight = max(rowHeight, sizes[i].height)
                rowWidth += sizes[i].width
            }
            rowWidth += spacing * CGFloat(row.count - 1)
            width = max(width, rowWidth)
            height += rowHeight + (n > 0 ? spacing : 0)
        }
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
        var y = bounds.minY
        for row in Self.rows(widths: sizes.map(\.width), maxWidth: bounds.width, spacing: spacing) {
            var x = bounds.minX
            let rowHeight = row.map { sizes[$0].height }.max() ?? 0
            for i in row {
                subviews[i].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(sizes[i]))
                x += sizes[i].width + spacing
            }
            y += rowHeight + spacing
        }
    }

    /// indexes of the chips on each line; a chip wider than the line gets a line to itself
    nonisolated static func rows(widths: [CGFloat], maxWidth: CGFloat, spacing: CGFloat) -> [[Int]] {
        var rows: [[Int]] = [], current: [Int] = [], used: CGFloat = 0
        for (i, w) in widths.enumerated() {
            let needed = current.isEmpty ? w : used + spacing + w
            if !current.isEmpty && needed > maxWidth {
                rows.append(current); current = [i]; used = w
            } else {
                current.append(i); used = needed
            }
        }
        if !current.isEmpty { rows.append(current) }
        return rows
    }
}
