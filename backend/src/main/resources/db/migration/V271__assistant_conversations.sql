-- Asystent AI: rozmowy osoby w sklepie z modelem, który odpowiada na pytania o sprzedaż i zakupy przez narzędzia
-- aplikacji. Rozmowę widzi tylko jej autor; usunięcie = znacznik.
create table assistant_conversations (
    id          uuid primary key,
    store_id    uuid          not null references stores (id),
    user_id     uuid          not null references users (id),
    title       varchar(200)  not null,
    created_at  timestamptz   not null,
    updated_at  timestamptz   not null,
    deleted_at  timestamptz
);

create index ix_assistant_conversations_owner on assistant_conversations (store_id, user_id, updated_at desc);

-- Wiadomość rozmowy: pytanie (USER) albo odpowiedź (ASSISTANT). Odpowiedź trzyma też artykuły, o które pytano
-- (JSON: dane z karty artykułu z chwili odpowiedzi), wywołane narzędzia (JSON: nazwa i argumenty) i zużycie tokenów.
create table assistant_messages (
    id               uuid primary key,
    conversation_id  uuid          not null references assistant_conversations (id),
    role             varchar(20)   not null,
    content          text          not null,
    articles         text,
    tool_calls       text,
    total_tokens     integer,
    created_at       timestamptz   not null
);

create index ix_assistant_messages_conversation on assistant_messages (conversation_id, created_at);
