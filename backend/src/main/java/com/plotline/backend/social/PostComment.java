package com.plotline.backend.social;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A comment on a chat message or a feed post. A reply sits under a top-level comment (parentId)
 * and names the person it answers (replyTo), who gets a notification.
 */
public class PostComment {
    private String id;
    private String creator;
    private String text;
    private String timestamp;                  // ISO-8601; null for comments from before they had one
    private String parentId;                   // null: a top-level comment
    private String replyTo;                    // a reply: who it answers
    private Map<String, List<String>> reactions = new LinkedHashMap<>();   // emoji → who reacted

    public PostComment() { }

    public PostComment(String id, String creator, String text, String timestamp) {
        this.id = id;
        this.creator = creator;
        this.text = text;
        this.timestamp = timestamp;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getCreator() { return creator; }
    public void setCreator(String creator) { this.creator = creator; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getTimestamp() { return timestamp; }
    public void setTimestamp(String timestamp) { this.timestamp = timestamp; }
    public String getParentId() { return parentId; }
    public void setParentId(String parentId) { this.parentId = parentId; }
    public String getReplyTo() { return replyTo; }
    public void setReplyTo(String replyTo) { this.replyTo = replyTo; }
    public Map<String, List<String>> getReactions() { return reactions; }
    public void setReactions(Map<String, List<String>> reactions) {
        this.reactions = reactions != null ? new LinkedHashMap<>(reactions) : new LinkedHashMap<>();
        this.reactions.replaceAll((emoji, users) -> new ArrayList<>(users));
    }
}
