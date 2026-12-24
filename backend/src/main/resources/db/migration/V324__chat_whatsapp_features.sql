-- Czat jak w WhatsAppie: edycja, przekazywanie, wiadomości systemowe, ankiety, głosówki, gwiazdki, „usuń u mnie”,
-- przypięte wiadomości i rozmowy, archiwum, wyciszenie na czas, dostarczenie wiadomości.

-- edited_at: treść zmieniona przez autora (poprzednie treści w chat_message_edits). forwarded: przekazana dalej z innej
-- rozmowy. system: informacja o zmianie w grupie („Anna dodaje: Jan”), nie liczy się jako nieprzeczytana i nie
-- powiadamia. poll_multiple: wiadomość jest ankietą (treść = pytanie), true = można wybrać kilka odpowiedzi.
alter table chat_messages
    add column edited_at     timestamptz,
    add column forwarded     boolean not null default false,
    add column system        boolean not null default false,
    add column poll_multiple boolean;

-- Poprzednie treści edytowanej wiadomości (zaszyfrowane jak wiadomość): nic nie znika.
create table chat_message_edits (
    id         uuid primary key,
    message_id uuid        not null references chat_messages (id),
    body       text        not null,
    created_at timestamptz not null
);

create index chat_message_edits_message_idx on chat_message_edits (message_id);

-- Wiadomość głosowa: rodzaj AUDIO, kształt fali do odtwarzacza (liczby 0-100 po przecinku).
alter table chat_attachments drop constraint chat_attachments_kind_check;
alter table chat_attachments
    add constraint chat_attachments_kind_check check (kind in ('FILE', 'IMAGE', 'VIDEO', 'AUDIO'));
alter table chat_attachments add column waveform text;

-- Odpowiedzi ankiety (label zaszyfrowany jak treść wiadomości) i głosy; zmiana głosu to znacznik i nowy wiersz.
create table chat_poll_options (
    id         uuid primary key,
    message_id uuid not null references chat_messages (id),
    position   int  not null,
    label      text not null,
    unique (message_id, position)
);

create table chat_poll_votes (
    id         uuid primary key,
    message_id uuid        not null references chat_messages (id),
    option_id  uuid        not null references chat_poll_options (id),
    user_id    uuid        not null references users (id),
    created_at timestamptz not null,
    removed_at timestamptz
);

create unique index chat_poll_votes_active_uq on chat_poll_votes (option_id, user_id) where removed_at is null;
create index chat_poll_votes_message_idx on chat_poll_votes (message_id) where removed_at is null;

-- Gwiazdka konta przy wiadomości; zdjęcie to znacznik.
create table chat_stars (
    id         uuid primary key,
    message_id uuid        not null references chat_messages (id),
    user_id    uuid        not null references users (id),
    created_at timestamptz not null,
    removed_at timestamptz
);

create unique index chat_stars_active_uq on chat_stars (user_id, message_id) where removed_at is null;

-- „Usuń u mnie”: wiadomość znika tylko temu kontu, przywrócenie to znacznik.
create table chat_message_hides (
    id         uuid primary key,
    message_id uuid        not null references chat_messages (id),
    user_id    uuid        not null references users (id),
    created_at timestamptz not null,
    removed_at timestamptz
);

create unique index chat_message_hides_active_uq on chat_message_hides (user_id, message_id) where removed_at is null;

-- Wiadomości przypięte w rozmowie (dla wszystkich, na 24 godziny, 7 albo 30 dni).
create table chat_message_pins (
    id              uuid primary key,
    conversation_id uuid        not null references chat_conversations (id),
    message_id      uuid        not null references chat_messages (id),
    pinned_by       uuid references users (id) on delete set null,
    pinned_at       timestamptz not null,
    expires_at      timestamptz not null,
    unpinned_by     uuid references users (id) on delete set null,
    unpinned_at     timestamptz
);

create unique index chat_message_pins_active_uq on chat_message_pins (message_id) where unpinned_at is null;
create index chat_message_pins_conversation_idx on chat_message_pins (conversation_id) where unpinned_at is null;

-- Stan rozmowy u konta (wiersz nadpisywany, sam układ listy): przypięta, zarchiwizowana, oznaczona jako nieprzeczytana.
create table chat_conversation_states (
    id              uuid primary key,
    user_id         uuid        not null references users (id),
    conversation_id uuid        not null references chat_conversations (id),
    pinned_at       timestamptz,
    archived_at     timestamptz,
    marked_unread   boolean     not null default false,
    updated_at      timestamptz not null,
    unique (user_id, conversation_id)
);

-- Wyciszenie na czas (8 godzin, tydzień); puste = zawsze.
alter table chat_mutes add column muted_until timestamptz;

-- Grupa, w której piszą tylko zarządzający czatem.
alter table chat_conversations add column admins_only_post boolean not null default false;

-- Do kiedy wiadomości rozmowy doszły na urządzenie konta (szare podwójne ptaszki); wiersz nadpisywany.
alter table chat_read_states add column delivered_at timestamptz;
