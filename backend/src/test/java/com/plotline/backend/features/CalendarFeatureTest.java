package com.plotline.backend.features;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Calendar page: your events, inviting friends, and sharing calendars with friends. */
class CalendarFeatureTest extends FeatureTestBase {

    private Map<String, Object> event(String owner, String title) {
        Map<String, Object> event = new HashMap<>();
        event.put("username", owner);
        event.put("id", UUID.randomUUID().toString());
        event.put("title", title);
        event.put("description", "");
        event.put("startDate", "2026-10-10T18:00:00Z");
        event.put("endDate", "2026-10-10T19:00:00Z");
        event.put("eventType", "user");
        event.put("recurrence", "none");
        event.put("invitedFriends", new ArrayList<>());
        event.put("friendsCanSee", true);
        return event;
    }

    private JsonNode events(User user) throws Exception {
        JsonNode response = ok(getAs(user, "/calendar/get-events").param("username", user.name()));
        assertThat(response.get("success").asBoolean()).isTrue();
        return response.get("events");
    }

    private JsonNode find(JsonNode events, String id) {
        for (JsonNode e : events) if (id.equals(e.path("id").asText())) return e;
        return null;
    }

    @Test
    @DisplayName("Create, read, edit and delete your own event")
    void ownEventLifecycle() throws Exception {
        User me = newUser();
        Map<String, Object> dinner = event(me.name(), "Dinner");
        String id = (String) dinner.get("id");

        JsonNode created = ok(postJson(me, "/calendar/create-event", dinner));
        assertThat(created.get("success").asBoolean()).isTrue();
        assertThat(find(events(me), id).get("title").asText()).isEqualTo("Dinner");

        dinner.put("title", "Late dinner");
        ok(postJson(me, "/calendar/update-event", dinner));
        assertThat(find(events(me), id).get("title").asText()).isEqualTo("Late dinner");

        ok(postJson(me, "/calendar/delete-event", Map.of("username", me.name(), "eventId", id)));
        assertThat(find(events(me), id)).isNull();
    }

    @Test
    @DisplayName("Delete All Events on a repeating event also deletes its dates that were changed on their own")
    void deleteSeriesTakesDetachedDates() throws Exception {
        User me = newUser();
        Map<String, Object> series = event(me.name(), "Gym");
        series.put("recurrence", "weekly");
        series.put("excludedDates", List.of("2026-10-17"));
        String seriesId = (String) series.get("id");
        ok(postJson(me, "/calendar/create-event", series));

        Map<String, Object> moved = event(me.name(), "Gym (moved)");
        moved.put("startDate", "2026-10-18T18:00:00Z");
        moved.put("endDate", "2026-10-18T19:00:00Z");
        moved.put("detachedFrom", seriesId);
        String movedId = (String) moved.get("id");
        ok(postJson(me, "/calendar/create-event", moved));
        Map<String, Object> other = event(me.name(), "Dinner");
        ok(postJson(me, "/calendar/create-event", other));
        assertThat(find(events(me), movedId).get("detachedFrom").asText()).isEqualTo(seriesId);

        // deleting only the changed date leaves the series
        Map<String, Object> moved2 = event(me.name(), "Gym (moved again)");
        moved2.put("detachedFrom", seriesId);
        ok(postJson(me, "/calendar/create-event", moved2));
        ok(postJson(me, "/calendar/delete-event", Map.of("username", me.name(), "eventId", moved2.get("id"))));
        assertThat(find(events(me), seriesId)).isNotNull();

        ok(postJson(me, "/calendar/delete-event", Map.of("username", me.name(), "eventId", seriesId)));
        assertThat(find(events(me), seriesId)).isNull();
        assertThat(find(events(me), movedId)).isNull();
        assertThat(find(events(me), (String) other.get("id"))).isNotNull();
    }

    @Test
    @DisplayName("Delete all events of one type (e.g. imported subscriptions) leaves the rest")
    void deleteByType() throws Exception {
        User me = newUser();
        Map<String, Object> keep = event(me.name(), "Keep me");
        ok(postJson(me, "/calendar/create-event", keep));
        Map<String, Object> gcal = event(me.name(), "From Google");
        gcal.put("id", "gcal_" + gcal.get("id"));
        gcal.put("eventType", "gcal");
        ok(postJson(me, "/calendar/batch-sync-gcal", Map.of("username", me.name(), "events", List.of(gcal))));
        assertThat(find(events(me), (String) gcal.get("id"))).isNotNull();

        ok(as(me, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/calendar/delete-by-type"))
                .param("username", me.name()).param("type", "gcal"));

        assertThat(find(events(me), (String) gcal.get("id"))).isNull();
        assertThat(find(events(me), (String) keep.get("id"))).isNotNull();
    }

    @Test
    @DisplayName("Apple Calendar sync replaces only Apple events; your own and Google events stay")
    void appleCalendarSync() throws Exception {
        User me = newUser();
        Map<String, Object> mine = event(me.name(), "Mine");
        ok(postJson(me, "/calendar/create-event", mine));
        Map<String, Object> google = event(me.name(), "From Google");
        google.put("id", "gcal_g1");
        ok(postJson(me, "/calendar/batch-sync-gcal", Map.of("username", me.name(), "events", List.of(google))));

        Map<String, Object> dentist = event(me.name(), "Dentist");
        dentist.put("id", "apple_a1_1791000000");
        Map<String, Object> gym = event(me.name(), "Gym");
        gym.put("id", "apple_a2_1791100000");
        ok(postJson(me, "/calendar/batch-sync-apple", Map.of("username", me.name(), "events", List.of(dentist, gym))));
        assertThat(find(events(me), "apple_a1_1791000000")).isNotNull();
        assertThat(find(events(me), "apple_a2_1791100000")).isNotNull();

        // next sync: the gym class was deleted in Apple Calendar, and a non-Apple id is ignored
        Map<String, Object> sneaky = event(me.name(), "Not from Apple");
        JsonNode after = ok(postJson(me, "/calendar/batch-sync-apple",
                Map.of("username", me.name(), "events", List.of(dentist, sneaky)))).get("events");
        assertThat(find(after, "apple_a1_1791000000")).isNotNull();
        assertThat(find(after, "apple_a2_1791100000")).isNull();
        assertThat(find(after, (String) sneaky.get("id"))).isNull();
        assertThat(find(after, (String) mine.get("id"))).isNotNull();
        assertThat(find(after, "gcal_g1")).isNotNull();

        // disconnect = sync nothing
        ok(postJson(me, "/calendar/batch-sync-apple", Map.of("username", me.name(), "events", List.of())));
        assertThat(find(events(me), "apple_a1_1791000000")).isNull();
        assertThat(find(events(me), "gcal_g1")).isNotNull();
    }

    @Test
    @DisplayName("You can't sync Apple events into someone else's calendar")
    void appleCalendarSyncOwnOnly() throws Exception {
        User me = newUser();
        User other = newUser();
        Map<String, Object> e = event(other.name(), "Planted");
        e.put("id", "apple_x_1");
        call(postJson(me, "/calendar/batch-sync-apple", Map.of("username", other.name(), "events", List.of(e))), 403);
        assertThat(find(events(other), "apple_x_1")).isNull();
    }

    @Test
    @DisplayName("Location is saved on create and edit, reaches an invited friend, and comes in with Google and Apple events")
    void eventLocation() throws Exception {
        User me = newUser();
        User friend = newUser();
        befriend(me, friend);

        Map<String, Object> lunch = event(me.name(), "Lunch");
        lunch.put("location", "Cafe Rio, 5 Elm St");
        lunch.put("invitedFriends", new ArrayList<>(List.of(friend.name())));
        String id = (String) lunch.get("id");
        ok(postJson(me, "/calendar/create-event", lunch));
        assertThat(find(events(me), id).get("location").asText()).isEqualTo("Cafe Rio, 5 Elm St");
        assertThat(find(events(friend), id).get("location").asText()).isEqualTo("Cafe Rio, 5 Elm St");

        lunch.put("location", "Chipotle");
        ok(postJson(me, "/calendar/update-event", lunch));
        assertThat(find(events(me), id).get("location").asText()).isEqualTo("Chipotle");
        assertThat(find(events(friend), id).get("location").asText()).isEqualTo("Chipotle");

        Map<String, Object> google = event(me.name(), "Soccer");
        google.put("id", "gcal_abc");
        google.put("location", "Field 3");
        ok(postJson(me, "/calendar/batch-sync-gcal", Map.of("username", me.name(), "events", List.of(google))));
        Map<String, Object> apple = event(me.name(), "Dentist");
        apple.put("id", "apple_xyz");
        apple.put("location", "Smile Dental");
        ok(postJson(me, "/calendar/batch-sync-apple", Map.of("username", me.name(), "events", List.of(apple))));
        assertThat(find(events(me), "gcal_abc").get("location").asText()).isEqualTo("Field 3");
        assertThat(find(events(me), "apple_xyz").get("location").asText()).isEqualTo("Smile Dental");
    }

    @Test
    @DisplayName("Repeating events keep their rule, end day and removed dates, also on an invited friend's copy")
    void repeatingEventDetails() throws Exception {
        User me = newUser();
        User friend = newUser();
        befriend(me, friend);

        Map<String, Object> standup = event(me.name(), "Standup");
        standup.put("recurrence", "weekdays");
        standup.put("recurrenceEnd", "2026-12-31");
        standup.put("excludedDates", List.of("2026-10-14"));
        standup.put("invitedFriends", new ArrayList<>(List.of(friend.name())));
        String id = (String) standup.get("id");
        ok(postJson(me, "/calendar/create-event", standup));

        for (JsonNode e : List.of(find(events(me), id), find(events(friend), id))) {
            assertThat(e.get("recurrence").asText()).isEqualTo("weekdays");
            assertThat(e.get("recurrenceEnd").asText()).isEqualTo("2026-12-31");
            assertThat(e.get("excludedDates").toString()).contains("2026-10-14");
        }

        // one more date taken out ("delete this event only")
        standup.put("excludedDates", List.of("2026-10-14", "2026-10-15"));
        ok(postJson(me, "/calendar/update-event", standup));
        assertThat(find(events(friend), id).get("excludedDates").toString()).contains("2026-10-15");
    }

    @Test
    @DisplayName("Imported events: syncing keeps who can see them and who's invited; friends' copies follow changes and removals")
    void importedEventKeepsPlotLineSettings() throws Exception {
        User me = newUser();
        User friend = newUser();
        befriend(me, friend);

        Map<String, Object> yoga = event(me.name(), "Yoga");
        yoga.put("id", "apple_yoga");
        yoga.put("recurrence", "custom");
        yoga.put("recurrenceRule", "FREQ=WEEKLY;BYDAY=TU,TH");
        ok(postJson(me, "/calendar/batch-sync-apple", Map.of("username", me.name(), "events", List.of(yoga))));
        assertThat(find(events(me), "apple_yoga").get("recurrenceRule").asText()).isEqualTo("FREQ=WEEKLY;BYDAY=TU,TH");

        // set in PlotLine: hidden from friends, one friend invited
        Map<String, Object> edited = new java.util.HashMap<>(yoga);
        edited.put("friendsCanSee", false);
        edited.put("invitedFriends", new ArrayList<>(List.of(friend.name())));
        ok(postJson(me, "/calendar/update-event", edited));
        assertThat(find(events(friend), "apple_yoga")).isNotNull();

        // the next sync (moved to 7pm in Apple Calendar) keeps both, and the friend's copy moves too
        yoga.put("startDate", "2026-10-10T23:00:00Z");
        yoga.put("endDate", "2026-10-11T00:00:00Z");
        ok(postJson(me, "/calendar/batch-sync-apple", Map.of("username", me.name(), "events", List.of(yoga))));
        JsonNode mine = find(events(me), "apple_yoga");
        assertThat(mine.get("friendsCanSee").asBoolean()).isFalse();
        assertThat(mine.get("invitedFriends").toString()).contains(friend.name());
        assertThat(find(events(friend), "apple_yoga").get("startDate").asText()).isEqualTo("2026-10-10T23:00:00Z");

        // deleted in Apple Calendar: gone from both calendars
        ok(postJson(me, "/calendar/batch-sync-apple", Map.of("username", me.name(), "events", List.of())));
        assertThat(find(events(me), "apple_yoga")).isNull();
        assertThat(find(events(friend), "apple_yoga")).isNull();
    }

    @Test
    @DisplayName("Invite a friend: they get a pending invite; accepting updates your RSVP list")
    void inviteFriendAccept() throws Exception {
        User me = newUser();
        User friend = newUser();
        befriend(me, friend);

        Map<String, Object> party = event(me.name(), "Party");
        party.put("invitedFriends", new ArrayList<>(List.of(friend.name())));
        String id = (String) party.get("id");
        ok(postJson(me, "/calendar/create-event", party));

        JsonNode invite = find(events(friend), id);
        assertThat(invite.get("status").asText()).isEqualTo("invite-pending");
        assertThat(invite.get("addedBy").asText()).isEqualTo(me.name());

        ok(postJson(friend, "/calendar/respond-event-invite",
                Map.of("username", friend.name(), "eventId", id, "accept", true)));

        assertThat(find(events(friend), id).get("status").asText()).isEqualTo("accepted");
        assertThat(find(events(me), id).get("inviteStatuses").get(friend.name()).asText()).isEqualTo("accepted");
    }

    @Test
    @DisplayName("Declining an invite removes it from your calendar and tells the host")
    void inviteFriendDecline() throws Exception {
        User me = newUser();
        User friend = newUser();
        befriend(me, friend);
        Map<String, Object> party = event(me.name(), "Party");
        party.put("invitedFriends", new ArrayList<>(List.of(friend.name())));
        String id = (String) party.get("id");
        ok(postJson(me, "/calendar/create-event", party));

        ok(postJson(friend, "/calendar/respond-event-invite",
                Map.of("username", friend.name(), "eventId", id, "accept", false)));

        assertThat(find(events(friend), id)).isNull();
        assertThat(find(events(me), id).get("inviteStatuses").get(friend.name()).asText()).isEqualTo("declined");
    }

    @Test
    @DisplayName("Calendar sharing: no access shows nothing; after accepting 'view' access you see visible events")
    void viewSharing() throws Exception {
        User owner = newUser();
        User viewer = newUser();
        befriend(owner, viewer);
        Map<String, Object> visible = event(owner.name(), "Visible");
        Map<String, Object> hidden = event(owner.name(), "Private");
        hidden.put("friendsCanSee", false);
        ok(postJson(owner, "/calendar/create-event", visible));
        ok(postJson(owner, "/calendar/create-event", hidden));

        JsonNode before = ok(getAs(viewer, "/calendar-access/shared-events")
                .param("ownerUsername", owner.name()).param("requesterUsername", viewer.name()));
        assertThat(before).isEmpty();

        JsonNode invite = ok(postJson(owner, "/calendar-access/send-invite",
                Map.of("fromUsername", owner.name(), "toUsername", viewer.name(), "level", "view", "requireApproval", false)));
        JsonNode incoming = ok(getAs(viewer, "/calendar-access/data").param("username", viewer.name())).get("pendingIncoming");
        assertThat(incoming).hasSize(1);
        ok(postJson(viewer, "/calendar-access/respond-invite",
                Map.of("recipientUsername", viewer.name(), "inviteId", invite.get("id").asText(), "accept", true)));

        JsonNode after = ok(getAs(viewer, "/calendar-access/shared-events")
                .param("ownerUsername", owner.name()).param("requesterUsername", viewer.name()));
        assertThat(after).hasSize(1);
        assertThat(after.get(0).get("title").asText()).isEqualTo("Visible");

        // revoking access hides it again
        ok(postJson(owner, "/calendar-access/revoke",
                Map.of("ownerUsername", owner.name(), "friendUsername", viewer.name(), "keepEvents", true)));
        assertThat(ok(getAs(viewer, "/calendar-access/shared-events")
                .param("ownerUsername", owner.name()).param("requesterUsername", viewer.name()))).isEmpty();
    }

    @Test
    @DisplayName("'Add' access with approval: a friend's event waits as pending until the owner approves")
    void addAccessWithApproval() throws Exception {
        User owner = newUser();
        User friend = newUser();
        befriend(owner, friend);
        JsonNode invite = ok(postJson(owner, "/calendar-access/send-invite",
                Map.of("fromUsername", owner.name(), "toUsername", friend.name(), "level", "add", "requireApproval", true)));
        ok(postJson(friend, "/calendar-access/respond-invite",
                Map.of("recipientUsername", friend.name(), "inviteId", invite.get("id").asText(), "accept", true)));

        Map<String, Object> suggestion = event(owner.name(), "Study group");
        suggestion.put("addedBy", friend.name());
        String id = (String) suggestion.get("id");
        ok(postJson(friend, "/calendar/create-event", suggestion));
        assertThat(find(events(owner), id).get("status").asText()).isEqualTo("pending");

        ok(postJson(owner, "/calendar-access/approve-event", Map.of("ownerUsername", owner.name(), "eventId", id)));
        assertThat(find(events(owner), id).get("status").asText()).isEqualTo("approved");
    }

    @Test
    @DisplayName("A friend with 'add' access can't skip your approval or change your events")
    void addAccessCantSkipApproval() throws Exception {
        User owner = newUser();
        User friend = newUser();
        User other = newUser();
        befriend(owner, friend);
        befriend(owner, other);
        JsonNode invite = ok(postJson(owner, "/calendar-access/send-invite",
                Map.of("fromUsername", owner.name(), "toUsername", friend.name(), "level", "add", "requireApproval", true)));
        ok(postJson(friend, "/calendar-access/respond-invite",
                Map.of("recipientUsername", friend.name(), "inviteId", invite.get("id").asText(), "accept", true)));

        // "approved", a non-plain type, invites and invite answers in the request are all ignored
        Map<String, Object> sneaky = event(owner.name(), "Rent due");
        sneaky.put("addedBy", friend.name());
        sneaky.put("eventType", "rent");
        sneaky.put("status", "approved");
        sneaky.put("invitedFriends", new ArrayList<>(List.of(other.name())));
        sneaky.put("inviteStatuses", Map.of(other.name(), "accepted"));
        String sneakyId = (String) sneaky.get("id");
        ok(postJson(friend, "/calendar/create-event", sneaky));
        JsonNode added = find(events(owner), sneakyId);
        assertThat(added.get("status").asText()).isEqualTo("pending");
        assertThat(added.get("eventType").asText()).isEqualTo("user");
        assertThat(added.get("invitedFriends").size()).isZero();
        assertThat(find(events(other), sneakyId)).isNull();

        // the owner's own event can't be replaced by reusing its id
        Map<String, Object> mine = event(owner.name(), "Dentist");
        String mineId = (String) mine.get("id");
        ok(postJson(owner, "/calendar/create-event", mine));
        Map<String, Object> overwrite = event(owner.name(), "Cancelled!");
        overwrite.put("id", mineId);
        overwrite.put("addedBy", friend.name());
        call(postJson(friend, "/calendar/create-event", overwrite), 403);
        assertThat(find(events(owner), mineId).get("title").asText()).isEqualTo("Dentist");

        // re-sending their own suggestion still just updates it
        sneaky.put("title", "Study group");
        ok(postJson(friend, "/calendar/create-event", sneaky));
        assertThat(find(events(owner), sneakyId).get("title").asText()).isEqualTo("Study group");
    }

    @Test
    @DisplayName("Rejecting a friend's suggested event removes it")
    void rejectSuggestedEvent() throws Exception {
        User owner = newUser();
        User friend = newUser();
        befriend(owner, friend);
        JsonNode invite = ok(postJson(owner, "/calendar-access/send-invite",
                Map.of("fromUsername", owner.name(), "toUsername", friend.name(), "level", "add", "requireApproval", true)));
        ok(postJson(friend, "/calendar-access/respond-invite",
                Map.of("recipientUsername", friend.name(), "inviteId", invite.get("id").asText(), "accept", true)));
        Map<String, Object> suggestion = event(owner.name(), "Spam");
        suggestion.put("addedBy", friend.name());
        ok(postJson(friend, "/calendar/create-event", suggestion));

        ok(postJson(owner, "/calendar-access/reject-event",
                Map.of("ownerUsername", owner.name(), "eventId", suggestion.get("id"))));

        assertThat(find(events(owner), (String) suggestion.get("id"))).isNull();
    }

    @Test
    @DisplayName("Without 'add' access you can't put events on someone's calendar")
    void noAddAccess() throws Exception {
        User owner = newUser();
        User stranger = newUser();
        Map<String, Object> sneaky = event(owner.name(), "Sneaky");
        sneaky.put("addedBy", stranger.name());

        call(postJson(stranger, "/calendar/create-event", sneaky), 403);
        assertThat(find(events(owner), (String) sneaky.get("id"))).isNull();
    }

    @Test
    @DisplayName("Only friends get event invites; strangers are dropped and no placeholder is saved (BUGS.md #2, #3)")
    void invitesOnlyFriends() throws Exception {
        User me = newUser();
        User friend = newUser();
        User stranger = newUser();
        befriend(me, friend);
        Map<String, Object> party = event(me.name(), "Party");
        party.put("invitedFriends", new ArrayList<>(List.of(friend.name(), stranger.name(), me.name())));
        String id = (String) party.get("id");

        ok(postJson(me, "/calendar/create-event", party));

        assertThat(find(events(friend), id)).isNotNull();
        assertThat(find(events(stranger), id)).isNull();
        assertThat(find(events(me), id).get("invitedFriends").toString()).isEqualTo("[\"" + friend.name() + "\"]");
    }

    @Test
    @DisplayName("Editing an event can't invite strangers either")
    void editInvitesOnlyFriends() throws Exception {
        User me = newUser();
        User friend = newUser();
        User stranger = newUser();
        befriend(me, friend);
        Map<String, Object> party = event(me.name(), "Party");
        party.put("invitedFriends", new ArrayList<>(List.of(friend.name())));
        String id = (String) party.get("id");
        ok(postJson(me, "/calendar/create-event", party));

        party.put("invitedFriends", new ArrayList<>(List.of(friend.name(), stranger.name())));
        ok(postJson(me, "/calendar/update-event", party));

        assertThat(find(events(stranger), id)).isNull();
        assertThat(find(events(me), id).get("invitedFriends").toString()).isEqualTo("[\"" + friend.name() + "\"]");
    }

    @Test
    @DisplayName("Events saved with the old placeholder come back without it")
    void oldPlaceholderStripped() throws Exception {
        User me = newUser();
        Map<String, Object> dinner = event(me.name(), "Dinner");
        String id = (String) dinner.get("id");
        ok(postJson(me, "/calendar/create-event", dinner));
        String key = "users/" + me.name() + "/calendar.json";
        String stored = new String(s3.getObjectAsBytes(b -> b.bucket("plotline-database-bucket").key(key)).asByteArray(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertThat(stored).contains("\"invitedFriends\":[]"); // so the placeholder really gets injected below
        s3.putObject(b -> b.bucket("plotline-database-bucket").key(key), software.amazon.awssdk.core.sync.RequestBody.fromString(
                stored.replace("\"invitedFriends\":[]", "\"invitedFriends\":[\"c-123-creator-user-c-987\"]")));

        assertThat(find(events(me), id).get("invitedFriends").toString()).isEqualTo("[]");
    }

    @Test
    @DisplayName("Removing a friend removes their event invites from both calendars")
    void unfriendRemovesInvites() throws Exception {
        User me = newUser();
        User friend = newUser();
        befriend(me, friend);
        Map<String, Object> party = event(me.name(), "Party");
        party.put("invitedFriends", new ArrayList<>(List.of(friend.name())));
        ok(postJson(me, "/calendar/create-event", party));

        ok(postJson(me, "/friends/remove",
                Map.of("senderUsername", me.name(), "receiverUsername", friend.name(), "status", "REMOVE")));

        assertThat(find(events(friend), (String) party.get("id"))).isNull();
    }
}
