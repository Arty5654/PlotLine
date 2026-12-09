package com.plotline.backend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.plotline.backend.dto.FriendList;
import com.plotline.backend.dto.RequestList;
import com.plotline.backend.dto.FriendRequest;
import com.plotline.backend.security.ActingUser;
import com.plotline.backend.security.CurrentUser;
import com.plotline.backend.security.ForbiddenException;
import com.plotline.backend.service.FriendsService;


import static com.plotline.backend.util.UsernameUtils.normalize;

@RestController
@RequestMapping("/friends")
public class FriendsController {
    private static final Logger log = LoggerFactory.getLogger(FriendsController.class);


    @Autowired
    private final FriendsService friendsService;

    public FriendsController(FriendsService friendsService) {
        this.friendsService = friendsService;
    }

    // names as people typed them ("ArtyNeon"; optional: web-layer tests have none)
    @Autowired(required = false)
    com.plotline.backend.social.DisplayNames names;

    /** the stored (lowercase) names as people typed them, in the same order; matching still ignores case */
    java.util.List<String> shown(java.util.List<String> usernames) {
        if (names == null || usernames == null || usernames.isEmpty()) return usernames;
        java.util.Map<String, String> display = names.lookup(usernames);
        return usernames.stream().map(u -> u == null ? null : display.getOrDefault(normalize(u), u))
                .collect(java.util.stream.Collectors.toList());
    }

    /**
     * Create or update a friend request.
     * When the status is "ACCEPTED" or "DECLINED" in the payload,
     * the service will handle it accordingly.
     */
    @PutMapping("/request")
    @ActingUser(value = {}, others = {"senderUsername", "receiverUsername"})
    public ResponseEntity<String> createOrUpdateFriendRequest(@RequestBody FriendRequest friendRequest) throws Exception {
        String status = friendRequest.getStatus();
        boolean answering = "ACCEPTED".equalsIgnoreCase(status) || "DECLINED".equalsIgnoreCase(status);
        if (answering) {
            // only the person who received a request can answer it, and only if it really exists
            CurrentUser.check(friendRequest.getReceiverUsername());
            String sender = normalize(friendRequest.getSenderUsername());
            boolean pending = friendsService.getFriendRequests(CurrentUser.require()).getPendingRequests().stream()
                    .anyMatch(r -> normalize(r).equals(sender));
            if (!pending && "ACCEPTED".equalsIgnoreCase(status)) {
                throw new ForbiddenException("That friend request doesn't exist.");
            }
        } else {
            CurrentUser.check(friendRequest.getSenderUsername());
        }

        try {
            String response = friendsService.createOrUpdateFriendRequest(friendRequest);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("createOrUpdateFriendRequest failed", e);
            return ResponseEntity.status(500).body("Error processing friend request");
        }
    }

    @GetMapping("/get-friends")
    public ResponseEntity<FriendList> getFriendList(@RequestParam String username) {
        try {
            FriendList friendList = friendsService.getFriendList(username);
            if (friendList != null) friendList.setFriends(shown(friendList.getFriends()));
            return ResponseEntity.ok(friendList);
        } catch (Exception e) {
            log.error("getFriendList failed", e);
            return ResponseEntity.status(500).body(null);
        }
    }

    @GetMapping("/get-friend-requests")
    @ActingUser(value = {}, others = {"username"})
    public ResponseEntity<RequestList> getFriendRequests(@RequestParam String username) {
        try {
            RequestList requestList = friendsService.getFriendRequests(username);
            if (!CurrentUser.is(username)) {
                // someone else's requests: only reveal whether *you* have one pending with them
                String me = CurrentUser.require();
                requestList.setPendingRequests(requestList.getPendingRequests().stream()
                        .filter(r -> normalize(r).equals(me)).collect(java.util.stream.Collectors.toList()));
            }
            if (requestList != null) requestList.setPendingRequests(shown(requestList.getPendingRequests()));
            return ResponseEntity.ok(requestList);
        } catch (Exception e) {
            log.error("getFriendRequests failed", e);
            return ResponseEntity.status(500).body(null);
        }
    }

    @PostMapping("/remove")
    @ActingUser(value = {}, others = {"senderUsername", "receiverUsername"})
    public ResponseEntity<String> removeFriend(@RequestBody FriendRequest friendRequest) {
        // you can only end a friendship you're part of
        if (!CurrentUser.is(friendRequest.getSenderUsername()) && !CurrentUser.is(friendRequest.getReceiverUsername())) {
            throw new ForbiddenException();
        }
        try {
            friendsService.removeFriend(friendRequest.getSenderUsername(), friendRequest.getReceiverUsername());
            return ResponseEntity.ok("Removed friend");
        } catch (Exception e) {
            log.error("removeFriend failed", e);
            return ResponseEntity.status(500).body("Error removing friend");
        }
    }
}
