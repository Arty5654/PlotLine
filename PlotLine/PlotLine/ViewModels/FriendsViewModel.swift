// FriendsViewModel.swift
// PlotLine
//
// Created by Alex Younkers on 4/18/25.
//

import SwiftUI

@MainActor
class FriendsViewModel: ObservableObject {
    
    @Published var friends: [String] = []
    @Published var pendingRequests: [String] = []
    /// the friends list has come back at least once (until then the page shows a spinner, not
    /// "No friends yet": a server that's starting up can take half a minute to answer)
    @Published var loaded = false
    /// the last load failed; the page retries every few seconds and clears this when one works
    @Published var loadFailed = false
    
    @Published var errorMessage: String?
    @Published var requestMessage: String?
    
    @Published var foundUser: String? = nil
    @Published var searchExecuted: Bool = false
    
    
    func loadFriends(for username: String) async {
        do {
            let friendList = try await FriendsAPI.fetchFriendList(username: username)
            friends = friendList.friends
            loaded = true
            loadFailed = false
        } catch {
            // shown on the page ("Couldn't load your friends"), not as an alert
            loadFailed = true
        }
    }
    
    /// the automatic refresh: no error alerts (offline for a moment is fine), and only changes trigger a redraw
    func refreshQuietly(for username: String) async {
        if let list = try? await FriendsAPI.fetchFriendList(username: username) {
            if list.friends != friends { friends = list.friends }
            if !loaded { loaded = true }
            if loadFailed { loadFailed = false }
        }
        if let requests = try? await FriendsAPI.fetchFriendRequests(username: username), requests.pendingRequests != pendingRequests {
            pendingRequests = requests.pendingRequests
        }
    }

    func loadPendingRequests(for username: String) async {
        do {
            let requestList = try await FriendsAPI.fetchFriendRequests(username: username)
            pendingRequests = requestList.pendingRequests
        } catch {
            loadFailed = true
        }
    }
    
    func sendFriendRequest(sender: String, receiver: String) async -> String {
        var resp = "Successfully sent friend request!"
        do {
            resp = try await FriendsAPI.createOrUpdateFriendRequest(
                senderUsername: sender,
                receiverUsername: receiver,
                status: "PENDING"
            )
        } catch {
            errorMessage = error.localizedDescription
        }
        return resp
    }
    
    // accept a friend request
    func acceptFriendRequest(sender: String, receiver: String) async{
        do {
            _ = try await FriendsAPI.createOrUpdateFriendRequest(
                senderUsername: sender,
                receiverUsername: receiver,
                status: "ACCEPTED"
            )
        } catch {
            errorMessage = error.localizedDescription
        }
        
    }
    
    // decline a friend request
    func declineFriendRequest(sender: String, receiver: String) async {
        do {
            _ = try await FriendsAPI.createOrUpdateFriendRequest(
                senderUsername: sender,
                receiverUsername: receiver,
                status: "DECLINED"
            )
        } catch {
            errorMessage = error.localizedDescription
        }
    }
    
    func removeFriend(user: String, friend: String) async {
        do {
            try await FriendsAPI.removeFriend(username: user, friendUsername: friend)
            await loadFriends(for: user)
            await loadPendingRequests(for: user)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
    
    func findUser(username: String) async {
        // reset before each new search
        searchExecuted = false
        foundUser = nil
        
        do {
            let exists = try await FriendsAPI.userExists(username: username)
            if exists {
                foundUser = username
            } else {
                foundUser = nil
            }
        } catch {
            foundUser = nil
            errorMessage = error.localizedDescription
        }
        
        searchExecuted = true
    }
    
    func searchUsernames(_ text: String) async -> [String] {
        do {
            return try await FriendsAPI.searchUsers(text)
        } catch {
            AppBanner.report("search usernames", error)
            return []
        }
    }
}
