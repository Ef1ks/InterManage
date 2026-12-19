-- Powiadomienia o przyjętych dostawach na grupę WhatsApp: grupa sklepu i kolejka wysyłki. Dane logowania do WhatsApp są
-- w osobnym serwisie (folder whatsapp/), nie w bazie.
create table whatsapp_store_settings (
    store_id   uuid primary key references stores (id),
    group_id   varchar(64),
    group_name varchar(200),
    enabled    boolean     not null default false,
    updated_by uuid references users (id),
    updated_at timestamptz not null
);

create table whatsapp_delivery_messages (
    id              uuid primary key,
    store_id        uuid        not null references stores (id),
    delivery_id     uuid        not null unique references deliveries (id),
    created_at      timestamptz not null,
    next_attempt_at timestamptz not null,
    attempts        integer     not null default 0,
    -- Ile części już doszło (opis, potem zdjęcia po kolei); ponowienie zaczyna od następnej.
    parts_sent      integer     not null default 0,
    last_error      varchar(500),
    sent_at         timestamptz,
    -- Porzucona: po ostatniej próbie, po wyłączeniu powiadomień albo anulowaniu dostawy.
    failed_at       timestamptz
);

create index whatsapp_delivery_messages_due on whatsapp_delivery_messages (next_attempt_at)
    where sent_at is null and failed_at is null;
create index whatsapp_delivery_messages_store on whatsapp_delivery_messages (store_id, created_at desc);
