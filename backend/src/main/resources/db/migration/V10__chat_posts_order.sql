-- Chat posts in the order they were saved: posts in the same second (an automatic "Has completed"
-- right after another post) came back in random order. posted_at now keeps the exact time, and
-- seq breaks any tie.
alter table chat_posts add column seq bigserial;
