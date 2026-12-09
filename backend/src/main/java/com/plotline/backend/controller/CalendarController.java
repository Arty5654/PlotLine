package com.plotline.backend.controller;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.plotline.backend.dto.*;
import com.plotline.backend.security.ActingUser;
import com.plotline.backend.security.CurrentUser;
import com.plotline.backend.security.ForbiddenException;
import com.plotline.backend.service.CalendarAccessService;
import com.plotline.backend.service.CalendarService;

@RestController
@RequestMapping("/calendar")
public class CalendarController {

    private final CalendarService calendarService;
    private final CalendarAccessService calendarAccessService;

    @Autowired
    public CalendarController(CalendarService calendarService, CalendarAccessService calendarAccessService) {
        this.calendarService = calendarService;
        this.calendarAccessService = calendarAccessService;
    }

    @GetMapping("/get-events")
    public ResponseEntity<EventsResponse> getEvents(@RequestParam String username) {
        try {
            List<EventDto> eventList = calendarService.getEvents(username);
            return ResponseEntity.ok(new EventsResponse(true, null, eventList));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(new EventsResponse(false, com.plotline.backend.util.ErrorMessages.forApp(e), null));
        }
    }

    @PostMapping("/create-event")
    @ActingUser(value = {}, others = {"username", "addedBy"})
    public ResponseEntity<EventResponse> createEvent(@RequestBody EventRequest request) {
        // your own calendar, or a friend's calendar they've given you "add" access to
        if (!CurrentUser.is(request.getUsername())) {
            String me = CurrentUser.require();
            if (!CurrentUser.is(request.getAddedBy()) || !calendarAccessService.hasAddAccess(request.getUsername(), me)) {
                throw new ForbiddenException("You don't have access to add to that calendar.");
            }
        } else if (request.getAddedBy() != null && !CurrentUser.is(request.getAddedBy())) {
            throw new ForbiddenException();
        }
        try {
            EventDto newEvent = new EventDto(
                request.getId(),
                request.getTitle(),
                request.getDescription(),
                request.getStartDate(),
                request.getEndDate(),
                request.getEventType(),
                request.getRecurrence(),
                request.getInvitedFriends()
            );
            newEvent.setLocation(request.getLocation());
            newEvent.setRecurrenceRule(request.getRecurrenceRule());
            newEvent.setRecurrenceEnd(request.getRecurrenceEnd());
            newEvent.setExcludedDates(request.getExcludedDates());
            newEvent.setDetachedFrom(request.getDetachedFrom());
            newEvent.setFriendsCanSee(request.isFriendsCanSee());
            newEvent.setAddedBy(request.getAddedBy());
            newEvent.setStatus(request.getStatus());
            if (request.getInviteStatuses() != null) newEvent.setInviteStatuses(request.getInviteStatuses());
            if (!CurrentUser.is(request.getUsername())) {
                // a friend adding to your calendar: always a plain event, waiting for your approval
                // unless you turned that off (decided by the server, never by the request), and they
                // can't invite people or answer invites for you
                newEvent.setEventType("user");
                newEvent.setStatus(null);
                newEvent.setInvitedFriends(new java.util.ArrayList<>());
                newEvent.setInviteStatuses(new java.util.HashMap<>());
            }

            EventDto createdEvent = calendarService.createEvent(newEvent, request.getUsername());
            return ResponseEntity.ok(new EventResponse(true, null, createdEvent));
        } catch (ForbiddenException e) {
            throw e;
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(new EventResponse(false, com.plotline.backend.util.ErrorMessages.forApp(e), null));
        }
    }

    @PostMapping("/update-event")
    @ActingUser(value = {"username"}, others = {"addedBy"})
    public ResponseEntity<EventResponse> updateEvent(@RequestBody EventRequest request) {
        try {
            EventDto updatedEvent = new EventDto(
                request.getId(),
                request.getTitle(),
                request.getDescription(),
                request.getStartDate(),
                request.getEndDate(),
                request.getEventType(),
                request.getRecurrence(),
                request.getInvitedFriends()
            );
            updatedEvent.setLocation(request.getLocation());
            updatedEvent.setRecurrenceRule(request.getRecurrenceRule());
            updatedEvent.setRecurrenceEnd(request.getRecurrenceEnd());
            updatedEvent.setExcludedDates(request.getExcludedDates());
            updatedEvent.setDetachedFrom(request.getDetachedFrom());
            updatedEvent.setFriendsCanSee(request.isFriendsCanSee());
            updatedEvent.setAddedBy(request.getAddedBy());
            updatedEvent.setStatus(request.getStatus());
            if (request.getInviteStatuses() != null) updatedEvent.setInviteStatuses(request.getInviteStatuses());

            EventDto savedEvent = calendarService.updateEvent(updatedEvent, request.getUsername());
            return ResponseEntity.ok(new EventResponse(true, null, savedEvent));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(new EventResponse(false, com.plotline.backend.util.ErrorMessages.forApp(e), null));
        }
    }

    @PostMapping("/delete-event")
    public ResponseEntity<EventResponse> deleteEvent(@RequestBody DeleteEventRequest request) {
      try {
          calendarService.deleteEvent(request.getEventId(), request.getUsername());
          return ResponseEntity.ok(new EventResponse(true, null, null));
      } catch (Exception e) {
          return ResponseEntity.badRequest().body(new EventResponse(false, com.plotline.backend.util.ErrorMessages.forApp(e), null));
      }
    }

    // POST /calendar/respond-event-invite
    // Body: { username, eventId, accept }
    @PostMapping("/respond-event-invite")
    public ResponseEntity<String> respondToEventInvite(@RequestBody java.util.Map<String, Object> body) {
        try {
            String username = (String) body.get("username");
            String eventId  = (String) body.get("eventId");
            boolean accept  = Boolean.TRUE.equals(body.get("accept"));
            boolean ok = calendarService.respondToEventInvite(username, eventId, accept);
            return ok ? ResponseEntity.ok("Success") : ResponseEntity.badRequest().body("Invite not found");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(com.plotline.backend.util.ErrorMessages.forApp(e));
        }
    }

    @PostMapping("/batch-sync-gcal")
    public ResponseEntity<EventsResponse> batchSyncGcal(@RequestBody BatchSyncGcalRequest request) {
        try {
            List<EventDto> result = calendarService.batchSyncGcalEvents(request.getUsername(), request.getEvents());
            return ResponseEntity.ok(new EventsResponse(true, null, result));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(new EventsResponse(false, com.plotline.backend.util.ErrorMessages.forApp(e), null));
        }
    }

    // Apple Calendar is read on the phone; the app sends the events from the calendars the user picked
    @PostMapping("/batch-sync-apple")
    public ResponseEntity<EventsResponse> batchSyncApple(@RequestBody BatchSyncGcalRequest request) {
        try {
            List<EventDto> result = calendarService.replaceImportedEvents(request.getUsername(), "apple_", request.getEvents());
            return ResponseEntity.ok(new EventsResponse(true, null, result));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(new EventsResponse(false, com.plotline.backend.util.ErrorMessages.forApp(e), null));
        }
    }

    @DeleteMapping("/delete-by-type")
    public ResponseEntity<String> deleteEventsByType(@RequestParam String username, @RequestParam String type) {
        try {
            calendarService.deleteEventsByType(username, type);
            return ResponseEntity.ok("Event deleted successfully");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(com.plotline.backend.util.ErrorMessages.forApp(e));
        }
    }


}

