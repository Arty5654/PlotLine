package com.plotline.backend.social;

import static com.plotline.backend.util.UsernameUtils.normalize;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;

/**
 * Comments, nested replies and reactions, shared by chat messages and feed posts. Replies are one
 * level deep: answering a reply puts yours under the same top-level comment, tagged with the
 * person you answered.
 */
public final class CommentThread {
    private CommentThread() { }

    public static final int MAX_TEXT = 1000;
    public static final int MAX_EMOJI = 16;

    /** a comment that can't be added, changed or deleted (and why) */
    public static class Refused extends RuntimeException {
        final HttpStatus status;
        public Refused(HttpStatus status, String message) { super(message); this.status = status; }
    }

    /** a new comment; `answering` (a comment id, or null for top-level) is the comment being replied to */
    public static PostComment add(List<PostComment> comments, String me, String text, String answering) {
        String clean = text == null ? "" : text.strip();
        if (clean.isEmpty()) throw new Refused(HttpStatus.BAD_REQUEST, "Write something first.");
        if (clean.length() > MAX_TEXT) throw new Refused(HttpStatus.BAD_REQUEST, "Keep it under " + MAX_TEXT + " characters.");
        PostComment comment = new PostComment(UUID.randomUUID().toString(), me, clean, Instant.now().toString());
        if (answering != null && !answering.isBlank()) {
            PostComment target = find(comments, answering);
            if (target == null) throw new Refused(HttpStatus.NOT_FOUND, "That comment was deleted.");
            comment.setParentId(target.getParentId() != null ? target.getParentId() : target.getId());
            comment.setReplyTo(target.getCreator());
        }
        comments.add(comment);
        return comment;
    }

    /**
     * Deletes a comment (and the replies under it, if it's top-level). Its writer can, and so can
     * the post's owner. Returns what was deleted.
     */
    public static List<PostComment> delete(List<PostComment> comments, String commentId, String me, String postOwner) {
        PostComment target = find(comments, commentId);
        if (target == null) return List.of();      // already gone
        if (!same(target.getCreator(), me) && !same(postOwner, me)) {
            throw new Refused(HttpStatus.FORBIDDEN, "You can only delete your own comments.");
        }
        List<PostComment> gone = new ArrayList<>();
        for (PostComment c : comments) {
            if (c == target || commentId.equals(c.getParentId())) gone.add(c);
        }
        comments.removeAll(gone);
        return gone;
    }

    /** adds or takes back my reaction on a comment; returns the comment */
    public static PostComment react(List<PostComment> comments, String commentId, String me, String emoji, boolean add) {
        PostComment target = find(comments, commentId);
        if (target == null) throw new Refused(HttpStatus.NOT_FOUND, "That comment was deleted.");
        setReaction(target.getReactions(), me, emoji, add);
        return target;
    }

    /** emoji → who reacted: adds me (once) or takes me off; an emoji nobody uses is dropped */
    public static boolean setReaction(Map<String, List<String>> reactions, String me, String emoji, boolean add) {
        checkEmoji(emoji);
        List<String> users = reactions.computeIfAbsent(emoji, e -> new ArrayList<>());
        boolean mine = users.stream().anyMatch(u -> same(u, me));
        boolean changed = false;
        if (add && !mine) { users.add(me); changed = true; }
        if (!add && mine) { users.removeIf(u -> same(u, me)); changed = true; }
        if (users.isEmpty()) reactions.remove(emoji);
        return changed;
    }

    public static void checkEmoji(String emoji) {
        if (emoji == null || emoji.isBlank() || emoji.length() > MAX_EMOJI) {
            throw new Refused(HttpStatus.BAD_REQUEST, "Pick an emoji.");
        }
    }

    /** account deletion: their comments (with the replies under them) and their reactions */
    public static boolean removeUser(List<PostComment> comments, String user) {
        Set<String> goneIds = new HashSet<>();
        for (PostComment c : comments) if (same(c.getCreator(), user)) goneIds.add(c.getId());
        boolean changed = comments.removeIf(c -> goneIds.contains(c.getId()) || goneIds.contains(c.getParentId()));
        for (PostComment c : comments) {
            for (List<String> users : c.getReactions().values()) changed |= users.removeIf(u -> same(u, user));
            c.getReactions().values().removeIf(List::isEmpty);
        }
        return changed;
    }

    /** for app versions from before threads: each comment as "name: text" ("@tag" first for replies) */
    public static List<String> asText(List<PostComment> comments) {
        List<String> out = new ArrayList<>();
        for (PostComment c : comments) out.add(c.getCreator() + ": " + plain(c));
        return out;
    }

    public static String plain(PostComment c) {
        return c.getReplyTo() != null ? "@" + c.getReplyTo() + " " + c.getText() : c.getText();
    }

    /** an old "name: text" comment */
    public static PostComment fromText(String line, String timestamp) {
        int split = line == null ? -1 : line.indexOf(": ");
        String creator = split > 0 ? line.substring(0, split) : "";
        String text = split > 0 ? line.substring(split + 2) : (line == null ? "" : line);
        return new PostComment(UUID.randomUUID().toString(), creator, text, timestamp);
    }

    public static PostComment find(List<PostComment> comments, String id) {
        if (id == null) return null;
        for (PostComment c : comments) if (id.equals(c.getId())) return c;
        return null;
    }

    public static String preview(String text) {
        String t = text == null ? "" : text.strip();
        return t.length() > 80 ? t.substring(0, 77) + "..." : t;
    }

    static boolean same(String a, String b) {
        return a != null && b != null && normalize(a).equals(normalize(b));
    }
}
