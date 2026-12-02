package com.plotline.backend.service;

import static com.plotline.backend.util.UsernameUtils.normalize;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plotline.backend.dto.ChatMessage;
import com.plotline.backend.social.CommentThread;
import com.plotline.backend.social.PostComment;
import com.plotline.backend.social.PostDeletedException;

/**
 * Chat posts, in Postgres (chat_posts): one row per post. A reaction or comment locks that row
 * while it's read, changed and saved, so changes from several server machines never undo each
 * other; a chat feed is one query (the newest 50 from you and your friends).
 */
@Service
public class ChatMessageService {
    private static final Logger log = LoggerFactory.getLogger(ChatMessageService.class);

    private static final DateTimeFormatter FORMATTER =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    /** how many posts a chat feed shows */
    static final int FEED_SIZE = 50;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public ChatMessageService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ChatMessage postMessage(String username, ChatMessage message) throws JsonProcessingException {
        String author = normalize(username);
        message.setId(UUID.randomUUID().toString());
        message.setCreator(author);
        message.setTimestamp(ZonedDateTime.now(ZoneOffset.UTC).format(FORMATTER));
        // a new post starts with no reactions or comments, whatever the app sent
        message.setReactions(new java.util.HashMap<>());
        message.setReactedBy(null);
        message.setReplies(new java.util.HashMap<>());
        message.setComments(null);
        insert(author, message, Instant.now());   // the exact time (the timestamp shown is to the second)
        return message;
    }

    /** a post as it is (also copies old S3 posts in); false if one with this id is already there */
    public boolean insert(String author, ChatMessage message) throws JsonProcessingException {
        return insert(author, message, postedAt(message));
    }

    private boolean insert(String author, ChatMessage message, Instant postedAt) throws JsonProcessingException {
        try {
            jdbc.update("insert into chat_posts (id, author, posted_at, message) values (?, ?, ?, ?::jsonb)",
                message.getId(), normalize(author), Timestamp.from(postedAt), objectMapper.writeValueAsString(message));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    private static Instant postedAt(ChatMessage message) {
        try {
            return OffsetDateTime.parse(message.getTimestamp()).toInstant();
        } catch (Exception e) {
            return Instant.now();
        }
    }

    /** Posts an automatic message ("Has completed …") unless this user already has one with that text. */
    public void postOnce(String username, String content) throws JsonProcessingException {
        Integer existing = jdbc.queryForObject(
            "select count(*) from chat_posts where author = ? and message->>'content' = ?", Integer.class, normalize(username), content);
        if (existing != null && existing > 0) return;
        postMessage(username, new ChatMessage(null, username, null, content));
    }

    /** Takes back an automatic message, e.g. when a goal is unchecked. */
    public void retract(String username, String content) {
        jdbc.update("delete from chat_posts where author = ? and message->>'content' = ?", normalize(username), content);
    }

    /** the newest posts from this user and their friends, newest first */
    public List<ChatMessage> getMessagesFor(String userId, List<String> friendIds) throws IOException {
        String[] authors = Stream.concat(friendIds.stream(), Stream.of(userId))
            .map(u -> normalize(u)).distinct().toArray(String[]::new);
        List<ChatMessage> messages = jdbc.query(con -> {
            var statement = con.prepareStatement(
                "select message from chat_posts where author = any(?) order by posted_at desc, seq desc limit ?");
            statement.setArray(1, con.createArrayOf("text", authors));
            statement.setInt(2, FEED_SIZE);
            return statement;
        }, (row, i) -> read(row.getString(1)));
        messages.forEach(ChatMessageService::ready);
        return messages;
    }

    private ChatMessage read(String json) {
        try {
            return objectMapper.readValue(json, ChatMessage.class);
        } catch (Exception e) {
            throw new IllegalStateException("Couldn't read a chat post", e);
        }
    }

    private static ChatMessage ready(ChatMessage msg) {
        msg.upgrade();
        msg.syncLegacy();
        return msg;
    }

    /** the post as it is now (a deleted one: PostDeletedException) */
    public ChatMessage get(String owner, String messageId) throws IOException {
        List<String> rows = jdbc.queryForList(
            "select message from chat_posts where id = ? and author = ?", String.class, messageId, normalize(owner));
        if (rows.isEmpty()) throw new PostDeletedException();
        return ready(read(rows.get(0)));
    }

    /** one change to a post: its row is locked while it's read, changed and saved */
    private ChatMessage change(String owner, String messageId, Consumer<ChatMessage> edit) {
        return jdbc.execute((ConnectionCallback<ChatMessage>) con -> {
            boolean auto = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                ChatMessage msg;
                try (var select = con.prepareStatement("select message from chat_posts where id = ? and author = ? for update")) {
                    select.setString(1, messageId);
                    select.setString(2, normalize(owner));
                    try (var rows = select.executeQuery()) {
                        if (!rows.next()) throw new PostDeletedException();
                        msg = read(rows.getString(1));
                    }
                }
                msg.upgrade();
                edit.accept(msg);
                msg.syncLegacy();
                try (var update = con.prepareStatement("update chat_posts set message = ?::jsonb where id = ?")) {
                    update.setString(1, objectMapper.writeValueAsString(msg));
                    update.setString(2, messageId);
                    update.executeUpdate();
                }
                con.commit();
                return msg;
            } catch (RuntimeException | java.sql.SQLException e) {
                con.rollback();
                throw e;
            } catch (Exception e) {
                con.rollback();
                throw new IllegalStateException(e);
            } finally {
                con.setAutoCommit(auto);
            }
        });
    }

    public ChatMessage react(String owner, String messageId, String me, String emoji, boolean add) throws IOException {
        CommentThread.checkEmoji(emoji);
        return change(owner, messageId, msg -> msg.react(me, emoji, add));
    }

    /** a comment, or a reply to one (`answering`); returns the post and the new comment */
    public record Commented(ChatMessage message, PostComment comment) { }

    public Commented comment(String owner, String messageId, String me, String text, String answering) throws IOException {
        PostComment[] added = new PostComment[1];
        ChatMessage msg = change(owner, messageId, m -> added[0] = CommentThread.add(m.getComments(), me, text, answering));
        return new Commented(msg, added[0]);
    }

    public ChatMessage deleteComment(String owner, String messageId, String me, String commentId) throws IOException {
        return change(owner, messageId, m -> CommentThread.delete(m.getComments(), commentId, me, m.getCreator()));
    }

    /** returns the post and the comment reacted to */
    public Commented reactToComment(String owner, String messageId, String me, String commentId, String emoji, boolean add) throws IOException {
        PostComment[] target = new PostComment[1];
        ChatMessage msg = change(owner, messageId, m -> target[0] = CommentThread.react(m.getComments(), commentId, me, emoji, add));
        return new Commented(msg, target[0]);
    }

    /** older app versions: take back one of my replies by its text */
    public ChatMessage removeReplyByText(String owner, String messageId, String me, String text) throws IOException {
        return change(owner, messageId, m -> {
            for (PostComment c : m.getComments()) {
                if (c.getCreator().equalsIgnoreCase(me) && (text.equals(c.getText()) || text.equals(CommentThread.plain(c)))) {
                    CommentThread.delete(m.getComments(), c.getId(), me, m.getCreator());
                    return;
                }
            }
        });
    }

    /** account deletion: their reactions and comments on this owner's posts */
    public void removeUserFrom(String owner, String user) {
        String who = "%\"" + normalize(user).replace("%", "") + "\"%";
        List<String> ids = jdbc.queryForList(
            "select id from chat_posts where author = ? and lower(message::text) like ?", String.class, normalize(owner), who);
        for (String id : ids) {
            try {
                change(owner, id, m -> m.removeUser(user));
            } catch (PostDeletedException e) {
                // deleted meanwhile
            } catch (Exception e) {
                log.warn("Couldn't remove {} from chat post {}: {}", user, id, e.getMessage());
            }
        }
    }

    /** the author deletes their post (with its reactions and comments); already gone: nothing to do */
    public void deletePost(String owner, String messageId) {
        jdbc.update("delete from chat_posts where id = ? and author = ?", messageId, normalize(owner));
    }

    /** account deletion: all of their own posts */
    public void deleteAllBy(String user) {
        jdbc.update("delete from chat_posts where author = ?", normalize(user));
    }
}
