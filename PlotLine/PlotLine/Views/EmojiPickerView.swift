//
//  EmojiPickerView.swift
//  PlotLine
//
//  Created by Alex Younkers on 4/23/25.
//

import SwiftUI

struct EmojiPickerView: View {
    let emojis: [String]
    let onSelect: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack {
            HStack {
                Button("Cancel") { dismiss() }
                Spacer()
            }
            .padding([.horizontal, .top])
            .overlay(Text("Pick an emoji").font(.headline).padding(.top))
            LazyVGrid(columns: Array(repeating: .init(.flexible()), count: 6), spacing: 20) {
                ForEach(emojis, id: \.self) { emoji in
                    Button(emoji) {
                        onSelect(emoji)
                    }
                    .font(.largeTitle)
                }
            }
            .padding()
            Spacer()
        }
    }
}
