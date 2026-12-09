package com.plotline.backend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.plotline.backend.dto.Trophy;
import com.plotline.backend.dto.UserProfile;
import com.plotline.backend.security.ActingUser;
import com.plotline.backend.security.CurrentUser;
import com.plotline.backend.service.FriendsService;
import com.plotline.backend.service.UserProfileService;

import static com.plotline.backend.util.UsernameUtils.normalize;


@RestController
@RequestMapping("/profile")
public class ProfileController {
    private static final Logger log = LoggerFactory.getLogger(ProfileController.class);

  
    @Autowired
    private final UserProfileService userProfileService;
    private final FriendsService friendsService;
    public ProfileController(UserProfileService userProfileService, FriendsService friendsService) {
        this.userProfileService = userProfileService;
        this.friendsService = friendsService;
    }

    @PutMapping("/save-user")
    public ResponseEntity<String> saveProfile(@RequestBody UserProfile profile) {
        userProfileService.saveProfile(profile);
        return ResponseEntity.ok("Profile saved successfully");

    }

    // name, birthday and city are only shown to the user and their friends
    @GetMapping("/get-user")
    @ActingUser(value = {}, others = {"username"})
    public ResponseEntity<UserProfile> getProfile(@RequestParam String username) throws IOException {
        UserProfile profile = userProfileService.getProfile(username);

        if (!CurrentUser.is(username) && !isFriend(username)) {
            UserProfile limited = new UserProfile();
            limited.setUsername(profile.getUsername() != null ? profile.getUsername() : username);
            return ResponseEntity.ok(limited);
        }

        return ResponseEntity.ok(profile);
    }

    private boolean isFriend(String username) {
        try {
            return friendsService.getFriendList(CurrentUser.require()).getFriends().stream()
                    .anyMatch(f -> normalize(f).equals(normalize(username)));
        } catch (Exception e) {
            return false;
        }
    }

    @GetMapping("/get-phone")
    public ResponseEntity<String> getPhone(@RequestParam String username) {
        String phone = userProfileService.getPhoneNum(username);

        if (phone == null) {
            log.debug("acc not found");
            return ResponseEntity.badRequest().body(null);
        }

        return ResponseEntity.ok(phone);
    }

    @PostMapping("/upload-profile-pic")
    public ResponseEntity<String> uploadProfilePicture(@RequestParam("file") MultipartFile file,
                                                       @RequestParam("username") String username) {

        log.debug("Upload request triggered");

        try {
            String imageUrl = userProfileService.uploadProfilePicture(file, username);
            return ResponseEntity.ok(imageUrl);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage()); // not a photo, or too large
        } catch (Exception e) {
            log.error("uploadProfilePicture failed", e);
            return ResponseEntity.status(500).body("Error uploading profile picture");
        }
    }

    // back to the placeholder; returns the picture's address, now without a version ("?v=")
    @PostMapping("/remove-profile-pic")
    public ResponseEntity<String> removeProfilePicture(@RequestParam("username") String username) {
        try {
            return ResponseEntity.ok(userProfileService.removeProfilePicture(username));
        } catch (Exception e) {
            log.error("removeProfilePicture failed", e);
            return ResponseEntity.status(500).body("Error removing profile picture");
        }
    }

    @GetMapping("/get-profile-pic")
    @ActingUser(value = {}, others = {"username"}) // pictures are public
    public ResponseEntity<Map<String, String>> getProfilePicture(@RequestParam String username) {   
        return ResponseEntity.ok(Collections.singletonMap("profilePicUrl", userProfileService.profilePictureUrl(username)));
    }

    // TROPHY ENDPOINTS 

    @GetMapping("/get-trophies")
    @ActingUser(value = {}, others = {"username"}) // trophies are public
    public List<Trophy> getUserTrophies(@RequestParam String username) throws Exception {
        return userProfileService.getTrophies(username);
    }

    @PostMapping("/increment-trophies")
    public List<Trophy> incrementTrophy(
        @RequestParam String username,
        @RequestParam String trophyId,
        @RequestParam int amount
    ) throws Exception {
        return userProfileService.incrementTrophy(username, trophyId, amount);
    }

    @PostMapping("/create-default-trophies")
    public List<Trophy> createDefaultTrophies(
        @RequestParam String username
    ) throws Exception {
        return userProfileService.createDefaultTrophies(username);
    }



}
