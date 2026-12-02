package com.plotline.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plotline.backend.testsupport.TestDatabase;

/** V8: comments saved as "name: text" become a thread the app can reply to, react to and delete. */
class FeedThreadMigrationTest {

    @Test
    @DisplayName("Old comments become thread entries with an id, writer and text, in order; posts without comments are untouched")
    void convertsOldComments() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(TestDatabase.newDatabase());
        UUID withComments = UUID.randomUUID(), without = UUID.randomUUID();
        for (UUID id : new UUID[] { withComments, without }) {
            jdbc.update("insert into feed_posts (id, username, author, comment, liked_by, comments) values (?, 'Alex', 'alex', 'hi', '{}', ?::jsonb)",
                    id, id == withComments ? "[\"sam: Nice: really nice\", \"no name here\", \"jo: 🔥\"]" : "[]");
        }
        jdbc.update("update feed_posts set thread = '[]'::jsonb");   // as before V8 ran

        String sql = Files.readString(Path.of("src/main/resources/db/migration/V8__feed_comment_threads.sql"));
        jdbc.execute(sql.substring(sql.indexOf("update feed_posts")));

        JsonNode thread = new ObjectMapper().readTree(jdbc.queryForObject("select thread::text from feed_posts where id = ?", String.class, withComments));
        assertThat(thread.size()).isEqualTo(3);
        assertThat(thread.get(0).get("creator").asText()).isEqualTo("sam");
        assertThat(thread.get(0).get("text").asText()).isEqualTo("Nice: really nice");
        assertThat(thread.get(1).get("creator").asText()).isEmpty();
        assertThat(thread.get(1).get("text").asText()).isEqualTo("no name here");
        assertThat(thread.get(2).get("text").asText()).isEqualTo("🔥");
        assertThat(thread.get(0).get("id").asText()).isNotEqualTo(thread.get(1).get("id").asText());
        assertThat(jdbc.queryForObject("select thread::text from feed_posts where id = ?", String.class, without)).isEqualTo("[]");
    }
}
