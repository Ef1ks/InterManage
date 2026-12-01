-- Motyw czatu (tło rozmowy) wybrany przez konto dla rozmowy, jak w WhatsAppie: ten sam w przeglądarce i w telefonie.
-- Wiersz nadpisywany, bo to sam wygląd (jak ustawienia pulpitu); DEFAULT = tło aplikacji.
create table chat_themes (
    id              uuid primary key,
    user_id         uuid        not null references users (id),
    conversation_id uuid        not null references chat_conversations (id),
    theme           text        not null
        check (theme in ('DEFAULT', 'SAND', 'MINT', 'SKY', 'LAVENDER', 'ROSE', 'PEACH', 'SLATE', 'DOODLE')),
    updated_at      timestamptz not null,
    unique (user_id, conversation_id)
);
