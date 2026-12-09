import SwiftUI

struct FriendsListSection: View {
    let friends: [String]
    var loaded = true
    var failed = false
    let onSelect: (String) -> Void

    enum Content: Equatable { case friends, loading, failed, empty }

    /// friends once there are any, else a spinner until the first answer, then "Couldn't load" or "No friends yet"
    static func content(hasFriends: Bool, loaded: Bool, failed: Bool) -> Content {
        if hasFriends { return .friends }
        if failed { return .failed }
        return loaded ? .empty : .loading
    }

    var body: some View {
        VStack(spacing: PLSpacing.sm) {
            PLSectionHeader(title: friends.isEmpty ? "Friends" : "Friends (\(friends.count))")

            switch Self.content(hasFriends: !friends.isEmpty, loaded: loaded, failed: failed) {
            case .loading:
                ProgressView()
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .plCard()
            case .failed:
                VStack(spacing: 8) {
                    Image(systemName: "wifi.exclamationmark")
                        .font(.title2)
                        .foregroundColor(PLColor.textSecondary)
                    Text("Couldn't load your friends")
                        .font(.headline)
                    Text("Trying again…")
                        .font(.subheadline)
                        .foregroundColor(PLColor.textSecondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .plCard()
            case .empty:
                VStack(spacing: 8) {
                    Image(systemName: "person.2")
                        .font(.title2)
                        .foregroundColor(PLColor.textSecondary)
                    Text("No friends yet")
                        .font(.headline)
                    Text("Tap + to find people, or share your invite link.")
                        .font(.subheadline)
                        .foregroundColor(PLColor.textSecondary)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .plCard()
            case .friends:
                VStack(spacing: 0) {
                    ForEach(Array(friends.enumerated()), id: \.element) { index, friend in
                        if index > 0 { Divider().padding(.leading, 48) }
                        Button { onSelect(friend) } label: {
                            HStack(spacing: 12) {
                                FriendProfilePicture(username: friend)
                                    .frame(width: 36, height: 36)
                                Text(Usernames.shown(friend))
                                    .foregroundColor(PLColor.textPrimary)
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.footnote.weight(.semibold))
                                    .foregroundColor(Color(.tertiaryLabel))
                            }
                            .padding(.vertical, 8)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .plCard()
            }
        }
    }
}
