-- Panel administratora, wykrywanie nieprawidłowości: alerty z reguł na logach żądań, logowań, zadań w tle i serwera.
-- Jeden otwarty alert na regułę i przedmiot (adres IP, login, zadanie…): kolejne wykrycia tylko go odświeżają
-- (last_seen_at, occurrences). Sprawdzony = resolved_at i kto; da się go przywrócić, nic nie znika.
create table admin_alerts (
    id            uuid primary key,
    rule          varchar(40)  not null,
    severity      varchar(10)  not null,
    subject       varchar(200) not null,
    title         varchar(300) not null,
    detail        text,
    link          varchar(500),
    first_seen_at timestamptz  not null,
    last_seen_at  timestamptz  not null,
    occurrences   integer      not null default 1,
    notified_at   timestamptz,
    resolved_at   timestamptz,
    resolved_by   uuid references users (id)
);

create unique index admin_alerts_open_uq on admin_alerts (rule, subject) where resolved_at is null;
create index admin_alerts_seen_idx on admin_alerts (last_seen_at desc, id desc);
create index admin_alerts_key_idx on admin_alerts (rule, subject, resolved_at desc);
