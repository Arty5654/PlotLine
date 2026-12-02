-- Feed comments become a thread: each comment has an id, a writer, a time, an optional parent
-- (a reply), who it answers, and emoji reactions with who reacted. The old "comments" column
-- ("name: text" strings) stays for app versions from before threads; the server fills it in
-- from the thread when it sends a post.
alter table feed_posts add column thread jsonb not null default '[]'::jsonb;

update feed_posts set thread = (
    select coalesce(jsonb_agg(jsonb_build_object(
               'id', md5(feed_posts.id::text || ':' || t.ord::text),
               'creator', case when position(': ' in t.c #>> '{}') > 1
                               then split_part(t.c #>> '{}', ': ', 1) else '' end,
               'text', case when position(': ' in t.c #>> '{}') > 1
                            then substr(t.c #>> '{}', position(': ' in t.c #>> '{}') + 2) else t.c #>> '{}' end,
               'reactions', '{}'::jsonb) order by t.ord), '[]'::jsonb)
    from jsonb_array_elements(feed_posts.comments) with ordinality as t(c, ord))
where jsonb_array_length(comments) > 0;
