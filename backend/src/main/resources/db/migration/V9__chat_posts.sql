-- Chat posts move from S3 (one file each) to Postgres: one row each, so a reaction or comment
-- locks just that post (two at once on different server machines both keep theirs), and a chat
-- feed is one query instead of downloading every friend's files. Existing posts are copied over
-- once on startup (S3DataImport "chat").
create table chat_posts (
    id        text primary key,
    author    text not null,              -- lowercase username
    posted_at timestamptz not null,
    message   jsonb not null              -- the whole message: content, reactions, who reacted, comments
);

create index chat_posts_author_time on chat_posts (author, posted_at desc);
