-- Rozmowa „Intermanage”: aplikacja pisze do osoby, że czeka na nią sprawa do załatwienia (faktura do wprowadzenia
-- ręcznie, makro, które stanęło, nowa MM, gazetka, lista z kolektora), z odnośnikiem do niej. Każdy ma swoją, jedną.
alter table chat_conversations drop constraint chat_conversations_kind_check;
alter table chat_conversations drop constraint chat_conversations_check1;
alter table chat_conversations drop constraint chat_conversations_check2;
alter table chat_conversations
    add constraint chat_conversations_kind_check check (kind in ('STORE', 'GROUP', 'DIRECT', 'SYSTEM')),
    add constraint chat_conversations_no_store_check check (kind not in ('DIRECT', 'SYSTEM') or store_id is null),
    -- SYSTEM: „<konto>:system”.
    add constraint chat_conversations_key_check check ((kind in ('DIRECT', 'SYSTEM')) = (direct_key is not null));

create unique index chat_conversations_system_uq on chat_conversations (direct_key) where kind = 'SYSTEM';

-- Sprawa w sklepie. Zostaje po załatwieniu, z tym, kto i kiedy ją załatwił. subject_id: czego dotyczy (id dostawy, MM,
-- listy…), żeby ta sama sprawa nie wracała drugą wiadomością.
create table chat_notices (
    id          uuid primary key,
    store_id    uuid         not null references stores (id),
    kind        varchar(30)  not null,
    subject_id  varchar(200) not null,
    label       varchar(300) not null,
    detail      varchar(500),
    -- Strona aplikacji, która otwiera tę sprawę.
    url         varchar(300) not null,
    created_at  timestamptz  not null,
    sent_at     timestamptz,
    reminded_at timestamptz,
    resolved_at timestamptz,
    resolved_by uuid references users (id) on delete set null,
    -- „Oznacz jako zrobione” w rozmowie: sprawa nie wraca, choć w aplikacji dalej wygląda na otwartą.
    by_hand     boolean      not null default false
);

create unique index chat_notices_open_uq on chat_notices (store_id, kind, subject_id) where resolved_at is null;
create index chat_notices_store_idx on chat_notices (store_id, kind, sent_at);

-- Wiadomość o sprawach: jeden sklep, zwykle jeden rodzaj spraw (przypomnienie dla kierownika może mieć kilka).
create table chat_notice_messages (
    message_id uuid primary key references chat_messages (id),
    store_id   uuid        not null references stores (id),
    kind       varchar(30) not null
);

create table chat_notice_items (
    message_id uuid not null references chat_messages (id),
    notice_id  uuid not null references chat_notices (id),
    -- Dopisek tylko w tej wiadomości, np. na kogo czeka MM.
    note       varchar(500),
    primary key (message_id, notice_id)
);

create index chat_notice_items_notice_idx on chat_notice_items (notice_id);

-- Sprawy starsze niż ta zmiana nie zasypują nikogo wiadomościami w dniu wdrożenia (jeden wiersz).
create table chat_notice_start (
    started_at timestamptz primary key
);
insert into chat_notice_start (started_at) values (now());
