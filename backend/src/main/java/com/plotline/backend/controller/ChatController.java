package com.plotline.backend.controller;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.plotline.backend.dto.ChatMessage;
import com.plotline.backend.security.ActingUser;
import com.plotline.backend.security.CurrentUser;
import com.plotline.backend.security.ForbiddenException;
import com.plotline.backend.service.ChatMessageService;
import com.plotline.backend.service.FriendsService;
import com.plotline.backend.social.CommentThread;
import com.plotline.backend.social.PostComment;

import static com.plotline.backend.util.UsernameUtils.normalize;

@RestController
@RequestMapping(path = "/chat", produces = MediaType.APPLICATION_JSON_VALUE)
public class ChatController {

    // phone notifications (optional: tests that build this service by hand have none)
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.plotline.backend.push.PushService push;

    // names as people typed them ("ArtyNeon"), for what the app shows
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.plotline.backend.social.DisplayNames names;

    private ChatMessage shown(ChatMessage message) { return names != null ? names.show(message) : message; }
    private String nameOf(String username) { return names != null ? names.of(username) : username; }

    // opens Friends on its Chat tab
    private void sendPush(String username, String title, String body) {
        if (push != null) push.send(username, new com.plotline.backend.push.PushService.Message(title, body, "friends", "chat"));
    }


    private final ChatMessageService chatService;
    private final FriendsService friendsService;

    public ChatController(ChatMessageService chatService,
                          FriendsService friendsService) {
        this.chatService = chatService;
        this.friendsService = friendsService;
    }

    // returns the feed of latest 50 messages for user and their friends
    @GetMapping("/get-feed")
    public List<ChatMessage> getFeed(@RequestParam String userId) throws Exception {

        List<String> friendIds = friendsService.getFriendList(userId).getFriends();
        List<ChatMessage> messages = chatService.getMessagesFor(userId, friendIds);
        return names != null ? names.showMessages(messages) : messages;

    }

    // creates a new message
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ActingUser({"userId", "creator"})
    public ChatMessage postMessage(@RequestParam String userId,
                                   @RequestBody ChatMessage message) throws JsonProcessingException {
        return shown(chatService.postMessage(userId, message));
    }

    // adds my reaction to a post (once per emoji; I can add several emojis)
    @PostMapping(path = "/{owner}/{messageId}/reactions",
                 consumes = MediaType.APPLICATION_JSON_VALUE)
    @ActingUser(others = {"owner"})
    public ChatMessage addReaction(@PathVariable String owner,
                                   @PathVariable String messageId,
                                   @RequestBody Map<String,String> body) throws IOException {
        requireOwnOrFriend(owner);
        String emoji = body.get("emoji");
        String me = CurrentUser.require();
        ChatMessage before = chatService.get(owner, messageId);
        boolean already = before != null && before.getReactedBy().getOrDefault(emoji, List.of()).stream().anyMatch(u -> u.equalsIgnoreCase(me));
        ChatMessage updated = chatService.react(owner, messageId, me, emoji, true);
        if (!already && !CurrentUser.is(owner)) sendPush(owner, "New reaction", nameOf(me) + " reacted " + emoji + " to your post.");
        return shown(updated);
    }

    // takes back my reaction
    @DeleteMapping(path = "/{owner}/{messageId}/reactions")
    @ActingUser(others = {"owner"})
    public ChatMessage removeReaction(@PathVariable String owner,
                                      @PathVariable String messageId,
                                      @RequestParam String emoji) throws IOException {
        requireOwnOrFriend(owner);
        return shown(chatService.react(owner, messageId, CurrentUser.require(), emoji, false));
    }

    // deletes my own post (with its reactions and comments)
    @DeleteMapping(path = "/{owner}/{messageId}")
    @ActingUser(others = {"owner"})
    public Map<String, Object> deletePost(@PathVariable String owner, @PathVariable String messageId) {
        if (!CurrentUser.is(owner)) throw new ForbiddenException("You can only delete your own posts.");
        chatService.deletePost(owner, messageId);
        return Map.of("success", true);
    }

    // comments: a top-level comment, or a reply to one ("replyTo": the comment answered)
    @PostMapping(path = "/{owner}/{messageId}/comments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ActingUser(others = {"owner"})
    public ChatMessage addComment(@PathVariable String owner,
                                  @PathVariable String messageId,
                                  @RequestBody Map<String,String> body) throws IOException {
        requireOwnOrFriend(owner);
        String me = CurrentUser.require();
        ChatMessageService.Commented done = chatService.comment(owner, messageId, me, body.get("text"), body.get("replyTo"));
        notifyComment(owner, me, done.comment());
        return shown(done.message());
    }

    // deletes a comment (and its replies): mine, or any on my own post
    @DeleteMapping(path = "/{owner}/{messageId}/comments/{commentId}")
    @ActingUser(others = {"owner"})
    public ChatMessage deleteComment(@PathVariable String owner,
                                     @PathVariable String messageId,
                                     @PathVariable String commentId) throws IOException {
        requireOwnOrFriend(owner);
        return shown(chatService.deleteComment(owner, messageId, CurrentUser.require(), commentId));
    }

    @PostMapping(path = "/{owner}/{messageId}/comments/{commentId}/reactions", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ActingUser(others = {"owner"})
    public ChatMessage reactToComment(@PathVariable String owner,
                                      @PathVariable String messageId,
                                      @PathVariable String commentId,
                                      @RequestBody Map<String,String> body) throws IOException {
        requireOwnOrFriend(owner);
        String me = CurrentUser.require();
        String emoji = body.get("emoji");
        ChatMessageService.Commented done = chatService.reactToComment(owner, messageId, me, commentId, emoji, true);
        String writer = done.comment().getCreator();
        if (!writer.equalsIgnoreCase(me)) sendPush(writer, "New reaction", nameOf(me) + " reacted " + emoji + " to your comment.");
        return shown(done.message());
    }

    @DeleteMapping(path = "/{owner}/{messageId}/comments/{commentId}/reactions")
    @ActingUser(others = {"owner"})
    public ChatMessage unreactToComment(@PathVariable String owner,
                                        @PathVariable String messageId,
                                        @PathVariable String commentId,
                                        @RequestParam String emoji) throws IOException {
        requireOwnOrFriend(owner);
        return shown(chatService.reactToComment(owner, messageId, CurrentUser.require(), commentId, emoji, false).message());
    }

    // older app versions: a reply is a top-level comment
    @PostMapping(path = "/{owner}/{messageId}/replies",
    consumes = MediaType.APPLICATION_JSON_VALUE)
    @ActingUser(others = {"owner"})
    public ChatMessage addReply(
      @PathVariable String owner,
      @PathVariable String messageId,
      @RequestBody Map<String,String> body) throws IOException {
        requireOwnOrFriend(owner);
        String userId = body.get("userId");
        String text   = body.get("text");
        if (userId == null || text == null) {
          throw new IllegalArgumentException("Missing userId or text");
        }
        String me = CurrentUser.require();
        ChatMessageService.Commented done = chatService.comment(owner, messageId, me, text, null);
        notifyComment(owner, me, done.comment());
        return shown(done.message());
    }

    // older app versions: takes back one of my replies by its text
    @DeleteMapping(path = "/{owner}/{messageId}/replies")
    @ActingUser(others = {"owner"})
    public ChatMessage removeReply(@PathVariable String owner,
                                   @PathVariable String messageId,
                                   @RequestParam String reply) throws IOException {
        requireOwnOrFriend(owner);
        return shown(chatService.removeReplyByText(owner, messageId, CurrentUser.require(), reply));
    }

    /** the person answered hears about a reply; the post's owner about any comment (once each, never yourself) */
    private void notifyComment(String owner, String me, PostComment comment) {
        String preview = CommentThread.preview(comment.getText());
        String answered = comment.getReplyTo();
        if (answered != null && !answered.equalsIgnoreCase(me)) {
            sendPush(answered, "New reply", nameOf(me) + " replied to you: " + preview);
        }
        if (!CurrentUser.is(owner) && (answered == null || !answered.equalsIgnoreCase(owner))) {
            sendPush(owner, "New comment", nameOf(me) + " commented on your post: " + preview);
        }
    }

    // you can react to / reply on your own messages and your friends' messages
    private void requireOwnOrFriend(String owner) throws IOException {
        if (CurrentUser.is(owner)) return;
        List<String> friends;
        try {
            friends = friendsService.getFriendList(CurrentUser.require()).getFriends();
        } catch (Exception e) {
            throw new IOException(e);
        }
        if (friends.stream().noneMatch(f -> normalize(f).equals(normalize(owner)))) {
            throw new ForbiddenException("You can only interact with your friends' messages.");
        }
    }
}
