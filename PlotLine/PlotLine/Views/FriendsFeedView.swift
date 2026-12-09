import SwiftUI

struct FriendsFeedView: View {
    @State private var posts: [FriendPost]
    @State private var isLoading: Bool

    /// posts to show before the first load (Xcode previews)
    init(previewPosts: [FriendPost] = []) {
        // reopening Friends shows the last feed at once while it refreshes, not a spinner
        let start = previewPosts.isEmpty ? FeedMemory.posts(for: Self.loggedInUser) : previewPosts
        _posts = State(initialValue: start)
        _isLoading = State(initialValue: start.isEmpty)
    }

    private static var loggedInUser: String { UserDefaults.standard.string(forKey: "loggedInUsername") ?? "Guest" }
    @State private var showOnlyMyPosts = false
    @State private var newComments: [UUID: String] = [:]
    @State private var replyingTo: [UUID: PostComment] = [:]
    @State private var sending: Set<UUID> = []
    @State private var pickingFor: FeedComment?
    @State private var whoReacted: FeedComment?
    @State private var deleting: FeedComment?
    @State private var selectedUser: String?
    // see loadFeed: an older refresh never undoes a newer change
    @State private var changes = 0
    @State private var loadsStarted = 0
    @State private var loadShown = 0

    /// a comment on a post (for the emoji picker, who reacted, and delete)
    struct FeedComment: Identifiable {
        let post: FriendPost
        let comment: PostComment
        var id: String { comment.id }
    }

    
    /* Fetch the logged-in username from UserDefaults */
    private var username: String {
        return UserDefaults.standard.string(forKey: "loggedInUsername") ?? "Guest"
    }
    
    private func isMine(_ post: FriendPost) -> Bool { post.username.lowercased() == username.lowercased() }

    // everyone's posts (yours included), or just yours; newest first
    private var filteredPosts: [FriendPost] {
        (showOnlyMyPosts ? posts.filter(isMine) : posts).reversed()
    }


    var body: some View {
        VStack(spacing: 0) {
            Picker("Show", selection: $showOnlyMyPosts) {
                Text("All").tag(false)
                Text("My posts").tag(true)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, PLSpacing.lg)
            .padding(.vertical, PLSpacing.sm)

            ScrollView {
                VStack(spacing: PLSpacing.md) {
                    if isLoading {
                        ProgressView("Loading feed…")
                            .padding(.top, PLSpacing.lg)
                    } else if filteredPosts.isEmpty {
                        VStack(spacing: 8) {
                            Image(systemName: "newspaper")
                                .font(.title2)
                                .foregroundColor(PLColor.textSecondary)
                            Text(showOnlyMyPosts ? "You haven't shared any goals yet." : "No posts yet.")
                                .font(.headline)
                            Text("Share a goal from Goals: swipe right on a weekly goal, or open a long-term goal and tap ⋯. Goals your friends share show up here too.")
                                .font(.subheadline)
                                .foregroundColor(PLColor.textSecondary)
                                .multilineTextAlignment(.center)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, PLSpacing.sm)
                        .plCard()
                    } else {
                        ForEach(filteredPosts, id: \.id) { post in
                            postCard(post)
                        }
                    }
                }
                .padding(.horizontal, PLSpacing.lg)
                .padding(.bottom, PLSpacing.lg)
            }
            .refreshable { await loadFeed() }
        }
        .navigationTitle("Friends Feed")
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(item: $selectedUser) { user in
            FriendProfileView(username: user)
        }
        .sheet(item: $pickingFor) { target in
            EmojiPickerView(emojis: ReactionEmojis.all) { emoji in
                Task { await reactToComment(target.comment, on: target.post, emoji: emoji, add: true) }
                pickingFor = nil
            }
            .presentationDetents([.medium])
        }
        .sheet(item: $whoReacted) { target in
            WhoReactedSheet(names: target.comment.reactions ?? [:], me: username)
        }
        // a centered alert (an action sheet pops up from the top of the feed on newer iOS)
        .alert("Delete this comment?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
               presenting: deleting) { target in
            Button("Delete", role: .destructive) {
                Task { await deleteComment(target.comment, on: target.post) }
            }
            Button("Cancel", role: .cancel) { }
        } message: { target in
            let replies = (target.post.thread ?? []).filter { $0.parentId == target.comment.id }.count
            Text(target.comment.parentId == nil && replies > 0
                 ? "Its \(replies == 1 ? "reply" : "\(replies) replies") will be deleted too."
                 : "This can't be undone.")
        }
        .task {
            await loadFeed()
            // friends' new comments and reactions show up within a few seconds (like Chat)
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 3_000_000_000)
                if Task.isCancelled { break }
                await loadFeed(quiet: true)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            Task { await loadFeed(quiet: true) }
        }
    }

    private func weeklyGoal(_ goal: WeeklyGoalShare) -> some View {
        let status = Self.dueStatus(goal)
        return VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                Image(systemName: goal.completed ? "checkmark.circle.fill" : status.overdue ? "exclamationmark.circle" : "circle")
                    .foregroundColor(goal.completed ? PLColor.success : status.overdue ? PLColor.warning : Color(.tertiaryLabel))
                Text(goal.name)
                    .font(.headline)
            }
            (Text(["Weekly goal", "\(goal.priority) priority"].joined(separator: " · "))
                .foregroundColor(PLColor.textSecondary)
             + Text(status.text.map { " · \($0)" } ?? "")
                .foregroundColor(status.overdue ? PLColor.warning : PLColor.textSecondary))
                .font(.caption)
        }
    }

    /// "Done", "Due Dec 9", or "Overdue, was due Oct 9" once the day has passed and it wasn't marked done
    /// (a post keeps the goal as it was when shared, so a goal from weeks ago would still say "Due Oct 9")
    static func dueStatus(_ goal: WeeklyGoalShare, now: Date = Date(), calendar: Calendar = .current) -> (text: String?, overdue: Bool) {
        if goal.completed { return ("Done", false) }
        guard let due = goal.dueDate.flatMap({ GoalReminder.dayFormatter.date(from: $0) }) else { return (nil, false) }
        let date = WeeklyGoalsView.shortDate(due)
        if calendar.startOfDay(for: due) < calendar.startOfDay(for: now) {
            return ("Overdue, was due \(date)", true)
        }
        return ("Due \(date)", false)
    }

    private func postCard(_ post: FriendPost) -> some View {
        let isMine = isMine(post)
        let likes = post.likedBy ?? []
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                FriendProfilePicture(username: post.username)
                    .frame(width: 32, height: 32)
                VStack(alignment: .leading, spacing: 1) {
                    Text(post.username)
                        .font(.subheadline.weight(.semibold))
                    if isMine, let audience = post.audience, !audience.isEmpty {
                        Text("Shared with \(audience.count == 1 ? audience[0] : "\(audience.count) friends")")
                            .font(.caption)
                            .foregroundColor(PLColor.textSecondary)
                    }
                }
                Spacer()
                if isMine {
                    Menu {
                        Button("Unshare", role: .destructive) { deletePost(post) }
                    } label: {
                        Image(systemName: "ellipsis")
                            .foregroundColor(PLColor.textSecondary)
                            .frame(width: 32, height: 32)
                    }
                    .accessibilityLabel("Post options")
                }
            }

            VStack(alignment: .leading, spacing: 6) {
                if let weekly = post.weeklyGoal {
                    weeklyGoal(weekly)
                } else {
                    Text(post.goal.title)
                        .font(.headline)
                    ForEach(post.goal.steps) { step in
                        HStack(spacing: 8) {
                            Image(systemName: step.isCompleted ? "checkmark.circle.fill" : "circle")
                                .foregroundColor(step.isCompleted ? PLColor.success : Color(.tertiaryLabel))
                            Text(step.name)
                                .foregroundColor(step.isCompleted ? PLColor.textPrimary : PLColor.textSecondary)
                        }
                        .font(.subheadline)
                    }
                }
                if let comment = post.comment, !comment.isEmpty {
                    Text(comment)
                        .font(.subheadline)
                        .foregroundColor(PLColor.textSecondary)
                }
            }

            Divider()

            HStack(spacing: 6) {
                if isMine {
                    Image(systemName: likes.isEmpty ? "heart" : "heart.fill")
                        .foregroundColor(.red)
                } else {
                    Button { likePost(post) } label: {
                        Image(systemName: Reactions.includes(likes, username) ? "heart.fill" : "heart")
                            .foregroundColor(.red)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Reactions.includes(likes, username) ? "Unlike" : "Like")
                }
                Text("\(likes.count) \(likes.count == 1 ? "like" : "likes")")
                    .font(.footnote)
                    .foregroundColor(PLColor.textSecondary)
                if isMine, !likes.isEmpty {
                    Text("· \(likes.joined(separator: ", "))")
                        .font(.footnote)
                        .foregroundColor(PLColor.textSecondary)
                        .lineLimit(1)
                }
                Spacer()
            }

            let comments = thread(of: post)
            if !comments.isEmpty {
                CommentThreadView(comments: comments, me: username, postOwner: post.username,
                                  actions: commentActions(for: post), compact: true)
            }

            // anyone who sees the post can comment, the author too (to answer)
            CommentComposer(
                text: Binding(get: { newComments[post.id] ?? "" }, set: { newComments[post.id] = $0 }),
                replyingTo: Binding(get: { replyingTo[post.id] }, set: { replyingTo[post.id] = $0 }),
                sending: sending.contains(post.id),
                me: username
            ) {
                Task { await commentOnPost(post) }
            }
        }
        .plCard()
    }

    /// the post's comments (an older server sends only "name: text")
    private func thread(of post: FriendPost) -> [PostComment] {
        if let thread = post.thread { return thread }
        return (post.comments ?? []).enumerated().map { i, line in
            let parts = line.split(separator: ":", maxSplits: 1).map { String($0).trimmingCharacters(in: .whitespaces) }
            return parts.count == 2 ? PostComment(id: "\(post.id)-\(i)", creator: parts[0], text: parts[1])
                                    : PostComment(id: "\(post.id)-\(i)", creator: "", text: line)
        }
    }

    private func commentActions(for post: FriendPost) -> CommentActions {
        CommentActions(
            reply: { replyingTo[post.id] = $0 },
            react: { pickingFor = FeedComment(post: post, comment: $0) },
            toggleReaction: { comment, emoji in
                Task { await reactToComment(comment, on: post, emoji: emoji, add: !Reactions.includes(comment.reactions?[emoji], username)) }
            },
            showReactions: { whoReacted = FeedComment(post: post, comment: $0) },
            delete: { deleting = FeedComment(post: post, comment: $0) },
            openProfile: { user in if !user.isEmpty && user.lowercased() != username.lowercased() { selectedUser = user } }
        )
    }

    private func fetchFriendsFeed() {
        Task { await loadFeed() }
    }

    /// `quiet`: the automatic refresh, which doesn't warn every few seconds when offline
    private func loadFeed(quiet: Bool = false) async {
        if posts.isEmpty { isLoading = true }
        loadsStarted += 1
        let load = loadsStarted, changesBefore = changes
        defer { if load >= loadsStarted { isLoading = false } }
        do {
            let data = try await SocialAPI.raw("GET", "/api/goals/friends-feed/\(SocialAPI.segment(username))")
            let fresh = try Self.decoder.decode([FriendPost].self, from: data)
            // a refresh from before my like/comment/reaction, or older than one already shown: skip it
            guard load > loadShown, changes == changesBefore else { return }
            loadShown = load
            posts = fresh
            FeedMemory.remember(fresh, for: username)
        } catch {
            if !quiet { AppBanner.report("load the goal feed", error, retry: { fetchFriendsFeed() }) }
        }
    }

    private func deletePost(_ post: FriendPost) {
        guard let url = URL(string: "\(BackendConfig.baseURLString)/api/goals/friends-feed/\(username)/post/\(post.id)") else { return }
        var request = URLRequest(url: url)
        request.httpMethod = "DELETE"
        BackendConfig.addApiKey(to: &request)
        URLSession.shared.dataTask(with: request) { _, response, error in
            guard (response as? HTTPURLResponse)?.statusCode == 200 else {
                AppBanner.report("delete your post", error, retry: { self.deletePost(post) })
                return
            }
            DispatchQueue.main.async { self.fetchFriendsFeed() }
        }.resume()
    }

    private var postPath: String { "/api/goals/friends-feed/\(SocialAPI.segment(username))/post" }

    private static let decoder: JSONDecoder = {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .iso8601
        return d
    }()

    /// the server's copy after a change
    private func replace(_ updated: FriendPost) {
        changes += 1
        if let i = posts.firstIndex(where: { $0.id == updated.id }) { posts[i] = updated }
    }

    /// a refused change says why; a deleted post leaves the feed
    private func failed(_ action: String, _ error: Error, _ post: FriendPost) {
        if let social = error as? SocialError, social.postDeleted {
            posts.removeAll { $0.id == post.id }
        }
        AppBanner.report(action, error)
    }

    private func likePost(_ post: FriendPost) {
        // the heart changes right away; the server confirms
        var liked = post
        var likers = liked.likedBy ?? []
        if Reactions.includes(likers, username) { likers.removeAll { $0.lowercased() == username.lowercased() } }
        else { likers.append(username) }
        liked.likedBy = likers
        replace(liked)
        Task {
            do {
                try await SocialAPI.raw("PUT", "\(postPath)/\(post.id)/like")
                changes += 1
                await loadFeed(quiet: true)
            } catch {
                replace(post)   // back to how it was
                failed("update your like", error, post)
            }
        }
    }

    private func commentOnPost(_ post: FriendPost) async {
        let text = (newComments[post.id] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        var body = ["text": text]
        if let target = replyingTo[post.id] { body["replyTo"] = target.id }
        sending.insert(post.id)
        defer { sending.remove(post.id) }
        do {
            let updated: FriendPost = try await SocialAPI.send("POST", "\(postPath)/\(post.id)/comments", body: body, decoder: Self.decoder)
            replace(updated)
            newComments[post.id] = ""
            replyingTo[post.id] = nil
        } catch {
            failed(body["replyTo"] == nil ? "post your comment" : "send your reply", error, post)   // the text stays in the box
        }
    }

    private func deleteComment(_ comment: PostComment, on post: FriendPost) async {
        do {
            let updated: FriendPost = try await SocialAPI.send("DELETE", "\(postPath)/\(post.id)/comments/\(SocialAPI.segment(comment.id))", decoder: Self.decoder)
            replace(updated)
        } catch {
            failed("delete the comment", error, post)
        }
    }

    private func reactToComment(_ comment: PostComment, on post: FriendPost, emoji: String, add: Bool) async {
        let path = "\(postPath)/\(post.id)/comments/\(SocialAPI.segment(comment.id))/reactions"
        do {
            let updated: FriendPost = add
                ? try await SocialAPI.send("POST", path, body: ["emoji": emoji], decoder: Self.decoder)
                : try await SocialAPI.send("DELETE", path, query: [URLQueryItem(name: "emoji", value: emoji)], decoder: Self.decoder)
            replace(updated)
        } catch {
            failed("update your reaction", error, post)
        }
    }
}

struct FriendPost: Identifiable, Codable {
    let id: UUID
    let username: String
    var goal: LongTermGoal        // for a weekly goal post the server fills this in for older app versions
    var weeklyGoal: WeeklyGoalShare? = nil
    var comment: String? // original post message
    /// nil = all friends; otherwise only these friends (the server only tells the author)
    var audience: [String]? = nil

    var likedBy: [String]?
    var comments: [String]?             // "name: text" (older servers send only these)
    var thread: [PostComment]? = nil    // comments with replies and reactions
}

/// A weekly goal as shared to the feed (a snapshot from when it was shared)
struct WeeklyGoalShare: Codable, Hashable {
    var name: String
    var priority: String
    var dueDate: String?   // "yyyy-MM-dd"
    var completed: Bool
}

/// The last feed loaded, per account, for this run of the app (nothing is written to disk).
@MainActor
enum FeedMemory {
    private static var byUser: [String: [FriendPost]] = [:]
    static func posts(for user: String) -> [FriendPost] { byUser[user.lowercased()] ?? [] }
    static func remember(_ posts: [FriendPost], for user: String) { byUser[user.lowercased()] = posts }
}
