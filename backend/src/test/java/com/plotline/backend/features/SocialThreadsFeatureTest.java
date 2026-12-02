package com.plotline.backend.features;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.plotline.backend.push.PushService;

/** Chat and feed comments: nested replies with a tag, reactions with names, deleting, deleted posts. */
class SocialThreadsFeatureTest extends FeatureTestBase {

    private static org.mockito.ArgumentMatcher<PushService.Message> says(String text) {
        return m -> m != null && (m.title() + " " + m.body()).contains(text);
    }

    private static org.mockito.ArgumentMatcher<String> is(User user) {
        return u -> u != null && u.equalsIgnoreCase(user.name());
    }

    private JsonNode comment(JsonNode message, String id) {
        for (JsonNode c : message.get("comments")) if (c.get("id").asText().equals(id)) return c;
        return null;
    }

    private static JsonNode last(JsonNode comments) {
        return comments.get(comments.size() - 1);
    }

    @Test
    @DisplayName("Chat reactions: tapping a friend's reaction adds mine; each emoji keeps who reacted; old apps still get counts")
    void chatReactions() throws Exception {
        User me = newUser(), friend = newUser();
        befriend(me, friend);
        String id = ok(json(me, post("/chat").param("userId", me.name()), Map.of("content", "Ran 5 miles"))).get("id").asText();

        ok(json(friend, post("/chat/{o}/{m}/reactions", me.name(), id), Map.of("emoji", "🔥")));
        ok(json(friend, post("/chat/{o}/{m}/reactions", me.name(), id), Map.of("emoji", "🔥")));   // twice: still one
        JsonNode both = ok(json(me, post("/chat/{o}/{m}/reactions", me.name(), id), Map.of("emoji", "🔥")));
        assertThat(both.path("reactions").path("🔥").asInt()).isEqualTo(2);
        assertThat(both.path("reactedBy").path("🔥").size()).isEqualTo(2);
        ok(json(friend, post("/chat/{o}/{m}/reactions", me.name(), id), Map.of("emoji", "👏")));     // several emojis

        JsonNode after = ok(deleteAs(friend, "/chat/{o}/{m}/reactions", me.name(), id).param("emoji", "🔥"));
        assertThat(after.path("reactions").path("🔥").asInt()).isEqualTo(1);
        assertThat(after.path("reactedBy").path("🔥").get(0).asText()).isEqualToIgnoringCase(me.name());
        assertThat(after.path("reactedBy").path("👏").get(0).asText()).isEqualToIgnoringCase(friend.name());
        verify(pushService).send(argThat(is(me)), argThat(says("reacted 🔥 to your post")));
    }

    @Test
    @DisplayName("Chat comments: replies nest under the comment, tag who they answer and notify them; old apps see plain replies")
    void chatReplies() throws Exception {
        User me = newUser(), friend = newUser(), other = newUser();
        befriend(me, friend);
        befriend(me, other);
        String id = ok(json(me, post("/chat").param("userId", me.name()), Map.of("content", "Who's running Saturday?"))).get("id").asText();

        JsonNode m = ok(json(friend, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "Me!")));
        String top = last(m.get("comments")).get("id").asText();
        verify(pushService).send(argThat(is(me)), argThat(says("commented on your post: Me!")));

        m = ok(json(other, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "What time?", "replyTo", top)));
        JsonNode reply = last(m.get("comments"));
        assertThat(reply.get("parentId").asText()).isEqualTo(top);
        assertThat(reply.get("replyTo").asText()).isEqualToIgnoringCase(friend.name());
        verify(pushService).send(argThat(is(friend)), argThat(says("replied to you: What time?")));

        // answering a reply: still under the same comment, tagged with the reply's writer
        m = ok(json(friend, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "8am", "replyTo", reply.get("id").asText())));
        JsonNode answer = last(m.get("comments"));
        assertThat(answer.get("parentId").asText()).isEqualTo(top);
        assertThat(answer.get("replyTo").asText()).isEqualToIgnoringCase(other.name());
        // old app versions: user → texts
        assertThat(m.path("replies").toString()).contains("Me!").contains("@" + other.name().toLowerCase() + " 8am");

        call(json(friend, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "   ")), 400);
    }

    @Test
    @DisplayName("Chat comments: I can delete mine, the post's owner can delete any; a top-level comment takes its replies; comments get reactions")
    void chatDeleteAndReact() throws Exception {
        User me = newUser(), friend = newUser(), other = newUser();
        befriend(me, friend);
        befriend(me, other);
        String id = ok(json(me, post("/chat").param("userId", me.name()), Map.of("content", "New PR"))).get("id").asText();
        String mine = last(ok(json(me, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "Thanks all"))).get("comments")).get("id").asText();
        String theirs = last(ok(json(friend, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "Nice"))).get("comments")).get("id").asText();
        ok(json(other, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "Agreed", "replyTo", theirs)));

        // a comment reaction names who reacted and tells the writer
        JsonNode reacted = ok(json(other, post("/chat/{o}/{m}/comments/{c}/reactions", me.name(), id, theirs), Map.of("emoji", "😂")));
        assertThat(comment(reacted, theirs).path("reactions").path("😂").get(0).asText()).isEqualToIgnoringCase(other.name());
        verify(pushService).send(argThat(is(friend)), argThat(says("reacted 😂 to your comment")));
        JsonNode unreacted = ok(deleteAs(other, "/chat/{o}/{m}/comments/{c}/reactions", me.name(), id, theirs).param("emoji", "😂"));
        assertThat(comment(unreacted, theirs).path("reactions").size()).isZero();

        call(deleteAs(friend, "/chat/{o}/{m}/comments/{c}", me.name(), id, mine), 403);   // not theirs, not their post
        JsonNode left = ok(deleteAs(me, "/chat/{o}/{m}/comments/{c}", me.name(), id, theirs));  // my post: any comment
        assertThat(left.get("comments").size()).isEqualTo(1);                                // its reply went with it
        assertThat(ok(deleteAs(me, "/chat/{o}/{m}/comments/{c}", me.name(), id, mine)).get("comments").size()).isZero();
    }

    /** an account whose name has capitals ("TCaps1a2b..."), as typed at sign-up */
    private User capitalized() throws Exception {
        String name = "TCaps" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        JsonNode response = call(withKey(post("/auth/signup")).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", name, "email", name.toLowerCase() + "@example.com",
                        "phone", "5555550123", "password", "Password1", "acceptedTerms", true))), 200);
        authService.updateUserRecord(name.toLowerCase(), r -> r.setIsVerified(true));
        return new User(name, response.get("token").asText());
    }

    @Test
    @DisplayName("Chat and comments show names as people typed them, not lowercase")
    void displayNames() throws Exception {
        User me = capitalized(), friend = capitalized();
        befriend(me, friend);
        String id = ok(json(me, post("/chat").param("userId", me.name()), Map.of("content", "Hi"))).get("id").asText();
        ok(json(friend, post("/chat/{o}/{m}/reactions", me.name(), id), Map.of("emoji", "🔥")));
        String top = last(ok(json(me, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "First"))).get("comments")).get("id").asText();
        ok(json(friend, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "Second", "replyTo", top)));

        JsonNode msg = null;
        for (JsonNode m : ok(getAs(friend, "/chat/get-feed").param("userId", friend.name()))) if (m.get("id").asText().equals(id)) msg = m;
        assertThat(msg.get("creator").asText()).isEqualTo(me.name());
        assertThat(msg.path("reactedBy").path("🔥").get(0).asText()).isEqualTo(friend.name());
        assertThat(msg.get("comments").get(0).get("creator").asText()).isEqualTo(me.name());
        assertThat(msg.get("comments").get(1).get("creator").asText()).isEqualTo(friend.name());
        assertThat(msg.get("comments").get(1).get("replyTo").asText()).isEqualTo(me.name());
        verify(pushService).send(argThat(is(me)), argThat(says(friend.name() + " replied to you: Second")));

        String postId = share(me, "Capitals");
        JsonNode p = ok(json(friend, post("/api/goals/friends-feed/{u}/post/{p}/comments", friend.name(), postId), Map.of("text", "Nice")));
        assertThat(last(p.get("thread")).get("creator").asText()).isEqualTo(friend.name());
        assertThat(p.get("comments").get(0).asText()).isEqualTo(friend.name() + ": Nice");
    }

    @Test
    @DisplayName("I can delete my own chat post (friends can't); then reacting to it says it was deleted")
    void deleteOwnChatPost() throws Exception {
        User me = newUser(), friend = newUser();
        befriend(me, friend);
        String id = ok(json(me, post("/chat").param("userId", me.name()), Map.of("content", "Oops, typo"))).get("id").asText();
        ok(json(friend, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "lol")));

        call(deleteAs(friend, "/chat/{o}/{m}", me.name(), id), 403);
        ok(deleteAs(me, "/chat/{o}/{m}", me.name(), id));
        assertThat(ok(getAs(friend, "/chat/get-feed").param("userId", friend.name())).toString()).doesNotContain("Oops, typo");
        JsonNode gone = call(json(friend, post("/chat/{o}/{m}/reactions", me.name(), id), Map.of("emoji", "🔥")), 404);
        assertThat(gone.get("error").asText()).isEqualTo("This post has been deleted.");
        ok(deleteAs(me, "/chat/{o}/{m}", me.name(), id));     // again: already gone, fine
    }

    @Test
    @DisplayName("Liking needs the post to be shared with you: strangers and friends it wasn't shared with are refused")
    void likesOnlyWhenShared() throws Exception {
        User me = newUser(), chosen = newUser(), other = newUser(), stranger = newUser();
        befriend(me, chosen);
        befriend(me, other);
        String postId = UUID.randomUUID().toString();
        Map<String, Object> goal = Map.of("id", UUID.randomUUID().toString(), "title", "Secret", "steps", List.of());
        ok(postJson(me, "/api/goals/friends-feed/" + me.name() + "/post", Map.of("id", postId, "username", me.name(),
                "goal", goal, "audience", List.of(chosen.name()))));

        ok(as(chosen, put("/api/goals/friends-feed/{u}/post/{p}/like", chosen.name(), postId)));
        call(as(other, put("/api/goals/friends-feed/{u}/post/{p}/like", other.name(), postId)), 403);
        call(as(stranger, put("/api/goals/friends-feed/{u}/post/{p}/like", stranger.name(), postId)), 403);
        ok(as(me, put("/api/goals/friends-feed/{u}/post/{p}/like", me.name(), postId)));   // the author can
        JsonNode mine = null;
        for (JsonNode p : ok(getAs(me, "/api/goals/friends-feed/{u}", me.name()))) if (p.get("id").asText().equals(postId)) mine = p;
        assertThat(mine.get("likedBy").size()).isEqualTo(2);
    }

    @Test
    @DisplayName("A deleted chat post: reacting or commenting says it was deleted")
    void deletedChatPost() throws Exception {
        User me = newUser(), friend = newUser();
        befriend(me, friend);
        String id = UUID.randomUUID().toString();      // a message that isn't there (deleted)
        JsonNode r = call(json(friend, post("/chat/{o}/{m}/reactions", me.name(), id), Map.of("emoji", "🔥")), 404);
        assertThat(r.get("error").asText()).isEqualTo("This post has been deleted.");
        call(json(friend, post("/chat/{o}/{m}/comments", me.name(), id), Map.of("text", "hi")), 404);
    }

    private String share(User me, String note) throws Exception {
        String postId = UUID.randomUUID().toString();
        Map<String, Object> goal = Map.of("id", UUID.randomUUID().toString(), "title", "Run a 5k", "steps", List.of());
        ok(postJson(me, "/api/goals/friends-feed/" + me.name() + "/post", Map.of("id", postId, "username", me.name(),
                "goal", goal, "comment", note, "likedBy", List.of(), "comments", List.of())));
        return postId;
    }

    @Test
    @DisplayName("Feed comments: reply with a tag, react, delete; old apps get \"name: text\"; strangers can't comment")
    void feedThread() throws Exception {
        User me = newUser(), friend = newUser(), other = newUser(), stranger = newUser();
        befriend(me, friend);
        befriend(me, other);
        String postId = share(me, "Week 1 done");
        String base = "/api/goals/friends-feed/{u}/post/{p}/comments";

        JsonNode p = ok(json(friend, post(base, friend.name(), postId), Map.of("text", "Go you!")));
        String top = last(p.get("thread")).get("id").asText();
        verify(pushService).send(argThat(is(me)), argThat(says("commented on your goal: Go you!")));

        p = ok(json(other, post(base, other.name(), postId), Map.of("text", "Join us next week", "replyTo", top)));
        JsonNode reply = last(p.get("thread"));
        assertThat(reply.get("parentId").asText()).isEqualTo(top);
        assertThat(reply.get("replyTo").asText()).isEqualToIgnoringCase(friend.name());
        verify(pushService).send(argThat(is(friend)), argThat(se -> se != null && se.body().contains("replied to you") && "feed".equals(se.tab())));

        p = ok(json(me, post(base + "/{c}/reactions", me.name(), postId, top), Map.of("emoji", "❤️")));
        assertThat(p.get("thread").get(0).path("reactions").path("❤️").get(0).asText()).isEqualToIgnoringCase(me.name());
        verify(pushService).send(argThat(is(friend)), argThat(says("reacted ❤️ to your comment")));

        // the feed shows the thread, plus the old strings
        JsonNode feed = ok(getAs(friend, "/api/goals/friends-feed/{u}", friend.name()));
        JsonNode shown = null;
        for (JsonNode post : feed) if (post.get("id").asText().equals(postId)) shown = post;
        assertThat(shown.get("thread").size()).isEqualTo(2);
        assertThat(shown.get("comments").get(0).asText()).isEqualToIgnoringCase(friend.name() + ": Go you!");

        call(json(stranger, post(base, stranger.name(), postId), Map.of("text", "hi")), 403);
        call(deleteAs(other, base + "/{c}", other.name(), postId, top), 403);
        p = ok(deleteAs(friend, base + "/{c}", friend.name(), postId, top));    // mine: with its reply
        assertThat(p.get("thread").size()).isZero();
        verify(pushService, never()).send(argThat(is(stranger)), argThat(says("")));
    }

    @Test
    @DisplayName("A deleted feed post: liking, commenting or reacting says it was deleted")
    void deletedFeedPost() throws Exception {
        User me = newUser(), friend = newUser();
        befriend(me, friend);
        String postId = share(me, "Gone soon");
        ok(deleteAs(me, "/api/goals/friends-feed/{u}/post/{p}", me.name(), postId));

        JsonNode like = call(as(friend, put("/api/goals/friends-feed/{u}/post/{p}/like", friend.name(), postId)), 404);
        assertThat(like.get("error").asText()).isEqualTo("This post has been deleted.");
        call(json(friend, post("/api/goals/friends-feed/{u}/post/{p}/comments", friend.name(), postId), Map.of("text", "nice")), 404);
        call(json(friend, post("/api/goals/friends-feed/{u}/post/{p}/comment", friend.name(), postId), Map.of("comment", "nice")), 404);
    }
}
