package com.plotline.backend.dto;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.plotline.backend.social.CommentThread;
import com.plotline.backend.social.PostComment;
  
public class ChatMessage {
    private String id;
    private String creator; 
    private String timestamp;
    private String content;
    private Map<String, Integer> reactions = new HashMap<>();
    private Map<String, List<String>> replies  = new HashMap<>();   // older app versions: user → reply texts
    private Map<String, List<String>> reactedBy = new LinkedHashMap<>();
    private List<PostComment> comments = new ArrayList<>();


    public ChatMessage() {}

    public ChatMessage(String id, String creator, String timestamp, String content) {
        this.id = id;
        this.creator = creator;
        this.timestamp = timestamp;
        this.content = content;
    }

    public String getId() {
        return id;
    }
    public void setId(String id) {
        this.id = id;
    }

    public String getCreator() {
        return creator;
    }
    public void setCreator(String creator) {
        this.creator = creator;
    }

    public String getTimestamp() {
        return timestamp;
    }
    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }

    public String getContent() {
        return content;
    }
    public void setContent(String content) {
        this.content = content;
    }

    public Map<String, Integer> getReactions() {
        return reactions;
    }
    public void setReactions(Map<String, Integer> reactions) {
        this.reactions = reactions;
    }

    public Map<String, List<String>> getReplies() {
        return replies;
    }
    public void setReplies(Map<String, List<String>> replies) {
        this.replies = replies;
    }

    /** emoji → who reacted (reactions from before names were kept count only in `reactions`) */
    public Map<String, List<String>> getReactedBy() { return reactedBy; }
    public void setReactedBy(Map<String, List<String>> reactedBy) {
        this.reactedBy = reactedBy != null ? new LinkedHashMap<>(reactedBy) : new LinkedHashMap<>();
        this.reactedBy.replaceAll((emoji, users) -> new ArrayList<>(users));
    }

    /** comments and their replies, oldest first */
    public List<PostComment> getComments() { return comments; }
    public void setComments(List<PostComment> comments) {
        this.comments = comments != null ? new ArrayList<>(comments) : new ArrayList<>();
    }

    /** adds or takes back this user's reaction; `reactions` keeps the count (older reactions have no name) */
    public void react(String user, String emoji, boolean add) {
        int before = reactions.getOrDefault(emoji, 0);
        int named = reactedBy.getOrDefault(emoji, List.of()).size();
        int unnamed = Math.max(0, before - named);
        CommentThread.setReaction(reactedBy, user, emoji, add);
        int count = unnamed + reactedBy.getOrDefault(emoji, List.of()).size();
        if (count > 0) reactions.put(emoji, count); else reactions.remove(emoji);
    }

    /** a message saved before comments had ids: its replies become comments (once) */
    public void upgrade() {
        if (!comments.isEmpty() || replies == null || replies.isEmpty()) return;
        List<String> users = new ArrayList<>(replies.keySet());
        java.util.Collections.sort(users);
        for (String user : users) {
            for (String text : replies.get(user)) {
                PostComment c = CommentThread.fromText(user + ": " + text, timestamp);
                comments.add(c);
            }
        }
    }

    /** keeps `replies` (user → texts) matching the comments, for app versions from before threads */
    public void syncLegacy() {
        Map<String, List<String>> legacy = new LinkedHashMap<>();
        for (PostComment c : comments) legacy.computeIfAbsent(c.getCreator(), k -> new ArrayList<>()).add(CommentThread.plain(c));
        replies = legacy;
    }

    /** account deletion: their reactions and comments on someone else's message */
    public boolean removeUser(String user) {
        boolean changed = false;
        for (String emoji : new ArrayList<>(reactedBy.keySet())) {
            if (reactedBy.get(emoji).stream().anyMatch(u -> u.equalsIgnoreCase(user))) {
                react(reactedBy.get(emoji).stream().filter(u -> u.equalsIgnoreCase(user)).findFirst().get(), emoji, false);
                changed = true;
            }
        }
        changed |= CommentThread.removeUser(comments, user);
        if (changed) syncLegacy();
        return changed;
    }
}
