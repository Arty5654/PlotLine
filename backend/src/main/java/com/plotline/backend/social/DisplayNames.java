package com.plotline.backend.social;

import static com.plotline.backend.util.UsernameUtils.normalize;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.plotline.backend.accounts.AccountDirectory;
import com.plotline.backend.dto.ChatMessage;
import com.plotline.backend.dto.FriendPost;

/**
 * Names as people typed them ("ArtyNeon"), for chat and comments. Messages, comments and
 * reactions store lowercase names (so matching ignores case); this swaps in display names just
 * before they're sent to the app, one database lookup per response. Unknown names stay as stored.
 */
@Component
public class DisplayNames {
    private static final Logger log = LoggerFactory.getLogger(DisplayNames.class);

    private final ObjectProvider<AccountDirectory> accounts;

    public DisplayNames(ObjectProvider<AccountDirectory> accounts) {
        this.accounts = accounts;
    }

    public Map<String, String> lookup(Collection<String> usernames) {
        AccountDirectory directory = accounts.getIfAvailable();
        if (directory == null || usernames.isEmpty()) return Map.of();
        try {
            return directory.displayNames(usernames);
        } catch (Exception e) {
            log.warn("Couldn't load display names: {}", e.getMessage());   // lowercase names still work
            return Map.of();
        }
    }

    /** one person's display name */
    public String of(String username) {
        if (username == null) return null;
        return lookup(List.of(username)).getOrDefault(normalize(username), username);
    }

    public ChatMessage show(ChatMessage message) {
        if (message != null) showMessages(List.of(message));
        return message;
    }

    public List<ChatMessage> showMessages(List<ChatMessage> messages) {
        Set<String> names = new HashSet<>();
        for (ChatMessage m : messages) {
            names.add(m.getCreator());
            m.getReactedBy().values().forEach(names::addAll);
            collect(m.getComments(), names);
        }
        Map<String, String> display = lookup(names);
        if (display.isEmpty()) return messages;
        for (ChatMessage m : messages) {
            m.setCreator(name(display, m.getCreator()));
            m.setReactedBy(rename(display, m.getReactedBy()));
            rename(display, m.getComments());
            m.syncLegacy();
        }
        return messages;
    }

    public FriendPost show(FriendPost post) {
        if (post != null) showPosts(List.of(post));
        return post;
    }

    public List<FriendPost> showPosts(List<FriendPost> posts) {
        Set<String> names = new HashSet<>();
        for (FriendPost p : posts) {
            names.add(p.getUsername());
            if (p.getLikedBy() != null) names.addAll(p.getLikedBy());
            collect(p.getThread(), names);
        }
        Map<String, String> display = lookup(names);
        if (display.isEmpty()) return posts;
        for (FriendPost p : posts) {
            p.setUsername(name(display, p.getUsername()));
            if (p.getLikedBy() != null) {
                Set<String> likers = new LinkedHashSet<>();
                for (String u : p.getLikedBy()) likers.add(name(display, u));
                p.setLikedBy(likers);
            }
            rename(display, p.getThread());
            p.setComments(CommentThread.asText(p.getThread()));
        }
        return posts;
    }

    private static void collect(List<PostComment> comments, Set<String> names) {
        for (PostComment c : comments) {
            names.add(c.getCreator());
            if (c.getReplyTo() != null) names.add(c.getReplyTo());
            c.getReactions().values().forEach(names::addAll);
        }
    }

    private static void rename(Map<String, String> display, List<PostComment> comments) {
        for (PostComment c : comments) {
            c.setCreator(name(display, c.getCreator()));
            if (c.getReplyTo() != null) c.setReplyTo(name(display, c.getReplyTo()));
            c.setReactions(rename(display, c.getReactions()));
        }
    }

    private static Map<String, List<String>> rename(Map<String, String> display, Map<String, List<String>> reactions) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        reactions.forEach((emoji, users) -> {
            List<String> shown = new ArrayList<>();
            for (String u : users) shown.add(name(display, u));
            out.put(emoji, shown);
        });
        return out;
    }

    private static String name(Map<String, String> display, String username) {
        return username == null ? null : display.getOrDefault(normalize(username), username);
    }
}
