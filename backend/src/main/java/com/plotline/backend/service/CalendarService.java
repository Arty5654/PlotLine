package com.plotline.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plotline.backend.dto.EventDto;
import com.plotline.backend.dto.EventRequest;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import static com.plotline.backend.util.UsernameUtils.normalize;

@Service
public class CalendarService {

    // phone notifications (optional: tests that build this service by hand have none)
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.plotline.backend.push.PushService push;

    // names as people typed them, for notification text (optional, like push)
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    com.plotline.backend.social.DisplayNames names;

    /** "artyneon" → "ArtyNeon" in a notification */
    private String shown(String username) {
        return names != null && username != null ? names.of(username) : username;
    }

    private void sendPush(String username, String title, String body, String destination) {
        if (push != null) push.send(username, new com.plotline.backend.push.PushService.Message(title, body, destination));
    }

    private static final Logger log = LoggerFactory.getLogger(CalendarService.class);


    private final S3Client s3Client;
    private final ObjectMapper objectMapper;
    private final String bucketName = "plotline-database-bucket";
    private final ReentrantLock lock = new ReentrantLock();
    private final UserProfileService userProfileService;
    private final CalendarAccessService calendarAccessService;

    public CalendarService(S3Client s3Client, UserProfileService userProfileService, CalendarAccessService calendarAccessService) {
        this.s3Client = s3Client;
        this.objectMapper = new ObjectMapper();
        this.userProfileService = userProfileService;
        this.calendarAccessService = calendarAccessService;
    }

    // marker of the placeholder string older events had in their invite lists
    private static final String OLD_PLACEHOLDER = "-creator-user-";

    /**
     * The invite list cut down to the owner's friends (BUGS.md #2): no strangers, not yourself,
     * no duplicates. Usernames come back normalized.
     */
    List<String> onlyFriends(String owner, List<String> invited) {
        List<String> result = new ArrayList<>();
        if (invited == null || invited.isEmpty()) return result;
        java.util.Set<String> friends = new java.util.HashSet<>();
        for (String f : friendsOf(owner)) friends.add(normalize(f));
        for (String person : invited) {
            String norm = normalize(person);
            if (friends.contains(norm) && !norm.equals(owner) && !result.contains(norm)) result.add(norm);
        }
        return result;
    }

    private List<String> friendsOf(String owner) {
        try {
            byte[] bytes = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(bucketName).key("users/" + owner + "/friends.json").build()).asByteArray();
            com.plotline.backend.dto.FriendList list = objectMapper.readValue(bytes, com.plotline.backend.dto.FriendList.class);
            return list.getFriends() != null ? list.getFriends() : List.of();
        } catch (software.amazon.awssdk.services.s3.model.NoSuchKeyException e) {
            return List.of(); // no friends yet
        } catch (Exception e) {
            throw new IllegalStateException("Couldn't read friends of " + owner, e);
        }
    }

    // get all events for the user
    public List<EventDto> getEvents(String username) {
        try {
            String key = "users/" + normalize(username) + "/calendar.json";

            GetObjectRequest getRequest = GetObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .build();

            ResponseBytes<GetObjectResponse> objectBytes = s3Client.getObjectAsBytes(getRequest);
            String eventsJson = new String(objectBytes.asByteArray(), StandardCharsets.UTF_8);

            // parse json into eventDto
            List<EventDto> eventList = objectMapper.readValue(eventsJson, new TypeReference<List<EventDto>>() {});
            // older events carry a placeholder in their invite lists (BUGS.md #3); drop it
            for (EventDto event : eventList) {
                if (event.getInvitedFriends() != null) {
                    event.getInvitedFriends().removeIf(f -> f == null || f.contains(OLD_PLACEHOLDER));
                }
            }
            return eventList;
        } catch (Exception e) {
            // return empty if error
            return new ArrayList<>();
        }
    }

    // add new event

    public EventDto createEvent(EventDto newEvent, String username) throws Exception {
        lock.lock(); // Ensure no race conditions
        try {
            String normUser = normalize(username);
            List<EventDto> existingEvents = getEvents(normUser);

            log.debug("{} is creating event: {}", username, newEvent.getTitle());

            // if it is rent, subscription, or goal, avoid duplication
            if (!"user".equals(newEvent.getEventType())) {
                log.debug("Type: {}", newEvent.getEventType());
                newEvent = avoidDupe(newEvent, existingEvents, normUser, newEvent.getEventType());
                return newEvent;
            }

            // If a friend (addedBy) is creating on someone else's calendar, enforce approval
            String addedBy = newEvent.getAddedBy();
            if (addedBy != null && !addedBy.equalsIgnoreCase(normUser)) {
                boolean requiresApproval = calendarAccessService.requiresApproval(normUser, addedBy);
                newEvent.setStatus(requiresApproval ? "pending" : "approved");

                // Upsert by ID — prevents duplicates if published more than once. Only an event this
                // friend added themselves: never one of the owner's, or another friend's
                for (int i = 0; i < existingEvents.size(); i++) {
                    if (existingEvents.get(i).getId().equals(newEvent.getId())) {
                        if (!addedBy.equalsIgnoreCase(String.valueOf(existingEvents.get(i).getAddedBy()))) {
                            throw new com.plotline.backend.security.ForbiddenException("That event isn't yours to change.");
                        }
                        existingEvents.set(i, newEvent);
                        saveEventsToS3(normUser, existingEvents);
                        return newEvent;
                    }
                }
            }
            
            
            // Event planner (creating calendar events) Trophy
            userProfileService.incrementTrophy(normUser, "calendar-events-created", 1);

            // only friends can be invited (anyone else is dropped from the list)
            newEvent.setInvitedFriends(new ArrayList<>(onlyFriends(normUser, newEvent.getInvitedFriends())));

            // add to each friend's calendar as a pending invite
            if (newEvent.getInvitedFriends() != null && !newEvent.getInvitedFriends().isEmpty()) {
                for (String friend : newEvent.getInvitedFriends()) {
                    String normFriend = normalize(friend);
                    List<EventDto> friendEvents = getEvents(normFriend);

                    EventDto friendEvent = new EventDto(
                        newEvent.getId(),
                        newEvent.getTitle(),
                        newEvent.getDescription(),
                        newEvent.getStartDate(),
                        newEvent.getEndDate(),
                        newEvent.getEventType(),
                        newEvent.getRecurrence(),
                        new java.util.ArrayList<>(List.of(normUser))
                    );
                    friendEvent.copyDetailsFrom(newEvent);
                    friendEvent.setStatus("invite-pending");
                    friendEvent.setAddedBy(normUser);
                    friendEvent.setFriendsCanSee(newEvent.isFriendsCanSee());
                    friendEvents.add(friendEvent);
                    saveEventsToS3(normFriend, friendEvents);

                    // Track invite status on creator's event
                    newEvent.getInviteStatuses().put(normFriend, "pending");
                    sendPush(normFriend, "Event invite", shown(normUser) + " invited you to \"" + newEvent.getTitle() + "\".", "calendar");
                }

                userProfileService.incrementTrophy(normUser, "friends-invited", newEvent.getInvitedFriends().size());
            }

            existingEvents.add(newEvent);
            // write to s3
            saveEventsToS3(normUser, existingEvents);

            return newEvent;
        } finally {
            lock.unlock(); // Ensure lock is released
        }
    }

    public EventDto updateEvent(EventDto updated, String username) throws Exception {
        String normUser = normalize(username);
        // only friends can be invited (anyone else is dropped from the list)
        updated.setInvitedFriends(new ArrayList<>(onlyFriends(normUser, updated.getInvitedFriends())));
        List<EventDto> existingEvents = getEvents(normUser);
        boolean found = false;
        EventDto previousVersion = null;

        for (int i = 0; i < existingEvents.size(); i++) {
            EventDto e = existingEvents.get(i);
            if (e.getId().equals(updated.getId())) {
                previousVersion = e;
                existingEvents.set(i, updated);
                found = true;
                break;
            }
        }

        if (!found) {
            throw new Exception("Event not found for ID: " + updated.getId());
        }

        saveEventsToS3(normUser, existingEvents);

        // Restore inviteStatuses from previousVersion — iOS client does not send them in update requests
        if (previousVersion != null
                && (updated.getInviteStatuses() == null || updated.getInviteStatuses().isEmpty())
                && previousVersion.getInviteStatuses() != null
                && !previousVersion.getInviteStatuses().isEmpty()) {
            updated.setInviteStatuses(new java.util.HashMap<>(previousVersion.getInviteStatuses()));
        }

        // Build set of new friends (already normalized friends only)
        java.util.Set<String> newFriendSet = new java.util.HashSet<>();
        if (updated.getInvitedFriends() != null) {
            newFriendSet.addAll(updated.getInvitedFriends());
        }

        // Build complete set of previously invited friends from BOTH invitedFriends and inviteStatuses
        java.util.Set<String> prevFriendSet = new java.util.HashSet<>();
        if (previousVersion != null) {
            if (previousVersion.getInvitedFriends() != null) {
                for (String f : previousVersion.getInvitedFriends()) prevFriendSet.add(normalize(f));
            }
            if (previousVersion.getInviteStatuses() != null) {
                prevFriendSet.addAll(previousVersion.getInviteStatuses().keySet());
            }
        }

        // Remove event from friends who were uninvited
        for (String oldFriend : prevFriendSet) {
            if (!newFriendSet.contains(oldFriend)) {
                updated.getInviteStatuses().remove(oldFriend);
                List<EventDto> friendEvents = getEvents(oldFriend);
                friendEvents.removeIf(e -> e.getId().equals(updated.getId()));
                saveEventsToS3(oldFriend, friendEvents);
            }
        }

        // Update or create the event copy for each current invited friend
        for (String friend : newFriendSet) {
            List<EventDto> friendEvents = getEvents(friend);
            boolean eventExistsForFriend = false;

            for (int i = 0; i < friendEvents.size(); i++) {
                if (friendEvents.get(i).getId().equals(updated.getId())) {
                    EventDto updatedFriendEvent = new EventDto(
                        updated.getId(), updated.getTitle(), updated.getDescription(),
                        updated.getStartDate(), updated.getEndDate(),
                        updated.getEventType(), updated.getRecurrence(),
                        new java.util.ArrayList<>(List.of(normUser))
                    );
                    updatedFriendEvent.copyDetailsFrom(updated);
                    // Preserve the friend's current invite status
                    updatedFriendEvent.setStatus(friendEvents.get(i).getStatus());
                    updatedFriendEvent.setAddedBy(normUser);
                    updatedFriendEvent.setFriendsCanSee(updated.isFriendsCanSee());
                    friendEvents.set(i, updatedFriendEvent);
                    eventExistsForFriend = true;
                    break;
                }
            }

            if (!eventExistsForFriend) {
                // Newly invited friend — add as invite-pending
                EventDto newFriendEvent = new EventDto(
                    updated.getId(), updated.getTitle(), updated.getDescription(),
                    updated.getStartDate(), updated.getEndDate(),
                    updated.getEventType(), updated.getRecurrence(),
                    new java.util.ArrayList<>(List.of(normUser))
                );
                newFriendEvent.copyDetailsFrom(updated);
                newFriendEvent.setStatus("invite-pending");
                newFriendEvent.setAddedBy(normUser);
                newFriendEvent.setFriendsCanSee(updated.isFriendsCanSee());
                friendEvents.add(newFriendEvent);
                updated.getInviteStatuses().put(friend, "pending");
                sendPush(friend, "Event invite", shown(normUser) + " invited you to \"" + updated.getTitle() + "\".", "calendar");
            }

            saveEventsToS3(friend, friendEvents);
        }

        // Re-save creator event if inviteStatuses changed (new friends added)
        saveEventsToS3(normUser, existingEvents);

        return updated;
    }

    // Friend accepts or declines an event invite
    public boolean respondToEventInvite(String friendUsername, String eventId, boolean accept) throws Exception {
        String normFriend = normalize(friendUsername);
        lock.lock();
        try {
            // Update friend's copy of the event
            List<EventDto> friendEvents = getEvents(normFriend);
            EventDto friendEvent = null;
            for (EventDto e : friendEvents) {
                if (e.getId().equals(eventId) &&
                        ("invite-pending".equals(e.getStatus()) || "accepted".equals(e.getStatus()))) {
                    friendEvent = e;
                    break;
                }
            }
            if (friendEvent == null) return false;

            String creator = friendEvent.getAddedBy();
            if (creator == null && friendEvent.getInvitedFriends() != null && !friendEvent.getInvitedFriends().isEmpty()) {
                creator = normalize(friendEvent.getInvitedFriends().get(0));
            }

            if (accept) {
                friendEvent.setStatus("accepted");
            } else {
                // Decline: remove the event from friend's calendar entirely
                friendEvents.removeIf(e -> e.getId().equals(eventId));
            }
            saveEventsToS3(normFriend, friendEvents);

            // Update creator's inviteStatuses
            if (creator != null) {
                String normCreator = normalize(creator);
                List<EventDto> creatorEvents = getEvents(normCreator);
                for (EventDto e : creatorEvents) {
                    if (e.getId().equals(eventId)) {
                        e.getInviteStatuses().put(normFriend, accept ? "accepted" : "declined");
                        break;
                    }
                }
                saveEventsToS3(normCreator, creatorEvents);
                sendPush(normCreator, accept ? "Invite accepted" : "Invite declined",
                        shown(normFriend) + (accept ? " is going to \"" : " can't make it to \"") + friendEvent.getTitle() + "\".", "calendar");
            }

            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Deletes an event, and the dates changed on their own from it if it repeats ("Delete All Events"). */
    public void deleteEvent(String eventId, String username) throws Exception {
        deleteOneEvent(eventId, username);
        for (EventDto event : getEvents(normalize(username))) {
            if (eventId.equals(event.getDetachedFrom())) deleteOneEvent(event.getId(), username);
        }
    }

    private void deleteOneEvent(String eventId, String username) throws Exception {
        String normUser = normalize(username);
        List<EventDto> existing = getEvents(normUser);

        // get event to delete by id
        EventDto eventToDelete = null;
        for (EventDto event : existing) {
            if (event.getId().equals(eventId)) {
                eventToDelete = event;
                break;
            }
        }

        if (eventToDelete == null) {
            throw new Exception("Event not found for ID: " + eventId);
        }

        // Only cascade to friends if this is the creator's copy (addedBy is null on creator's copy)
        if (eventToDelete.getAddedBy() == null) {
            java.util.Set<String> friendsToClean = new java.util.HashSet<>();
            if (eventToDelete.getInviteStatuses() != null) {
                friendsToClean.addAll(eventToDelete.getInviteStatuses().keySet());
            }
            if (eventToDelete.getInvitedFriends() != null) {
                for (String f : eventToDelete.getInvitedFriends()) friendsToClean.add(normalize(f));
            }
            for (String friend : friendsToClean) {
                List<EventDto> friendEvents = getEvents(friend);
                friendEvents.removeIf(event -> event.getId().equals(eventId));
                saveEventsToS3(friend, friendEvents);
            }
        }

        existing.removeIf(event -> event.getId().equals(eventId));
        saveEventsToS3(normUser, existing);
    }

    // write to s3 func
    private void saveEventsToS3(String username, List<EventDto> events) throws Exception {
        try {
            String key = "users/" + normalize(username) + "/calendar.json";
            String eventsJson = objectMapper.writeValueAsString(events);
    
            //System.out.println("Preparing to save to S3: " + eventsJson);
    
            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .contentType("application/json")
                    .build();
    
            s3Client.putObject(putRequest, RequestBody.fromString(eventsJson));
            log.debug("Successfully saved to S3 for user: {}", username);
        } catch (Exception e) {
            log.error("Error saving to S3: {}", e.getMessage());
            log.error("saveEventsToS3 failed", e);
        }
    }
    

    private EventDto avoidDupe(EventDto newEvent, List<EventDto> existingEvents, String username, String type) {
        lock.lock(); // Ensure no race conditions
        try {
            EventDto existing = null;
    
            if (type.equals(newEvent.getEventType())) {
                // find existing event, if any
                for (EventDto e : existingEvents) {
                    if (type.equals(e.getEventType()) && e.getTitle().equals(newEvent.getTitle())) {
                        existing = e;
                        break;
                    }
                }
            }
    
            if (existing != null) {
                // if event exists, update it
                existing.setDescription(newEvent.getDescription());
                existing.setLocation(newEvent.getLocation());
                existing.setStartDate(newEvent.getStartDate());
                existing.setEndDate(newEvent.getEndDate());
    
                existingEvents.set(existingEvents.indexOf(existing), existing);
    
                saveEventsToS3(username, existingEvents);
                return existing;
            }
    
            // if event does not exist, create it
            existingEvents.add(newEvent);
    
            for (int i = 0; i < existingEvents.size(); i++) {
                log.debug("Event {}: {}", i, existingEvents.get(i).getTitle());
            }
    
            saveEventsToS3(username, existingEvents);
        } catch (Exception e) {
            return new EventDto(); // return empty if error
        } finally {
            lock.unlock(); // Ensure lock is released
        }
    
        return newEvent;
    }
    


    // Replace all gcal_ events in one S3 read + write — used by Google Calendar batch sync
    public List<EventDto> batchSyncGcalEvents(String username, List<EventDto> incomingGcalEvents) throws Exception {
        return replaceImportedEvents(username, "gcal_", incomingGcalEvents);
    }

    /**
     * Replaces every event whose id starts with `prefix` (one imported calendar) with `incoming`,
     * in one S3 read + write. Other events are untouched; incoming events without the prefix are
     * ignored, so a sync can only ever change that calendar's events.
     */
    public List<EventDto> replaceImportedEvents(String username, String prefix, List<EventDto> incoming) throws Exception {
        String normUser = normalize(username);
        List<EventDto> result = new java.util.ArrayList<>();
        Map<String, EventDto> previous = new java.util.HashMap<>();
        for (EventDto e : getEvents(normUser)) {
            if (e.getId().startsWith(prefix)) previous.put(e.getId(), e);
            else result.add(e);
        }
        List<EventDto> changedWithFriends = new java.util.ArrayList<>();
        if (incoming != null) {
            for (EventDto e : incoming) {
                if (e.getId() == null || !e.getId().startsWith(prefix)) continue;
                // the details come from Apple/Google; who can see it and who's invited are set in PlotLine
                EventDto before = previous.remove(e.getId());
                if (before != null) {
                    e.setFriendsCanSee(before.isFriendsCanSee());
                    e.setInvitedFriends(before.getInvitedFriends() == null ? new java.util.ArrayList<>() : before.getInvitedFriends());
                    e.setInviteStatuses(before.getInviteStatuses() == null ? new java.util.HashMap<>() : before.getInviteStatuses());
                    if (!e.getInvitedFriends().isEmpty() && !e.sameDetails(before)) changedWithFriends.add(e);
                } else {
                    e.setInvitedFriends(new java.util.ArrayList<>());
                }
                result.add(e);
            }
        }
        saveEventsToS3(normUser, result);

        // invited friends see the change, and an event deleted there leaves their calendars too
        for (EventDto e : changedWithFriends) updateFriendCopies(e);
        for (EventDto gone : previous.values()) {
            for (String friend : invitedOf(gone)) {
                List<EventDto> friendEvents = getEvents(friend);
                if (friendEvents.removeIf(f -> f.getId().equals(gone.getId()))) saveEventsToS3(friend, friendEvents);
            }
        }
        return result;
    }

    private static java.util.Set<String> invitedOf(EventDto event) {
        java.util.Set<String> friends = new java.util.HashSet<>();
        if (event.getInvitedFriends() != null) for (String f : event.getInvitedFriends()) friends.add(normalize(f));
        if (event.getInviteStatuses() != null) friends.addAll(event.getInviteStatuses().keySet());
        return friends;
    }

    /** an imported event changed in Apple/Google: the copies on invited friends' calendars follow */
    private void updateFriendCopies(EventDto event) throws Exception {
        for (String friend : invitedOf(event)) {
            List<EventDto> friendEvents = getEvents(friend);
            boolean changed = false;
            for (EventDto copy : friendEvents) {
                if (!copy.getId().equals(event.getId())) continue;
                copy.setTitle(event.getTitle());
                copy.setDescription(event.getDescription());
                copy.setStartDate(event.getStartDate());
                copy.setEndDate(event.getEndDate());
                copy.setRecurrence(event.getRecurrence());
                copy.copyDetailsFrom(event);
                changed = true;
            }
            if (changed) saveEventsToS3(friend, friendEvents);
        }
    }

    public void deleteEventsByType(String username, String type) throws Exception {
      String normUser = normalize(username);
      List<EventDto> existing = getEvents(normUser);

      existing.removeIf(event -> event.getEventType().equals(type));
      saveEventsToS3(normUser, existing);
    }

    // Called when two users unfriend — cleans up event invites in both directions
    public void removeEventInvitesBetween(String userA, String userB) {
        try {
            String u1 = normalize(userA);
            String u2 = normalize(userB);
            cleanupEventsForUser(u1, u2);
            cleanupEventsForUser(u2, u1);
        } catch (Exception ignored) {}
    }

    // For `owner`: remove events invited by `exFriend`, and remove exFriend from invite tracking
    private void cleanupEventsForUser(String owner, String exFriend) throws Exception {
        List<EventDto> events = getEvents(owner);
        boolean changed = false;

        List<EventDto> toKeep = new java.util.ArrayList<>();
        for (EventDto event : events) {
            // Drop events that exFriend invited owner to
            String addedBy = event.getAddedBy() != null ? normalize(event.getAddedBy()) : "";
            if (exFriend.equals(addedBy)) {
                changed = true;
                continue;
            }

            // Remove exFriend from this user's own event invite tracking
            if (event.getInviteStatuses() != null && event.getInviteStatuses().containsKey(exFriend)) {
                event.getInviteStatuses().remove(exFriend);
                changed = true;
            }
            if (event.getInvitedFriends() != null) {
                boolean removed = event.getInvitedFriends().removeIf(f -> exFriend.equals(normalize(f)));
                if (removed) changed = true;
            }

            toKeep.add(event);
        }

        if (changed) saveEventsToS3(owner, toKeep);
    }

}
