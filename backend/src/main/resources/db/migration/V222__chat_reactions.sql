-- Reakcje emotką na wiadomość czatu. Osoba może dać kilka różnych emotek, każdą raz; zdjęcie reakcji to znacznik
-- removed_at, a ponowna reakcja to nowy wiersz (jak chat_mutes).
create table chat_reactions (
    id         uuid primary key,
    message_id uuid        not null references chat_messages (id),
    user_id    uuid        not null references users (id),
    emoji      text        not null check (char_length(emoji) between 1 and 32),
    created_at timestamptz not null,
    removed_at timestamptz
);

create unique index chat_reactions_active_uq on chat_reactions (message_id, user_id, emoji) where removed_at is null;
create index chat_reactions_message_idx on chat_reactions (message_id) where removed_at is null;
