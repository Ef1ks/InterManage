-- Identyfikator wiadomości nadany przez przeglądarkę albo telefon przed wysłaniem. Wysyłka bez sieci ponawia się
-- sama, a odpowiedź serwera może zaginąć po zapisie: ten sam identyfikator od tego samego autora oddaje już zapisaną
-- wiadomość zamiast dodawać ją drugi raz. Kolumna bez wartości domyślnej, więc dodanie nie przepisuje tabeli.
alter table chat_messages add column client_id uuid;

create unique index chat_messages_author_client_uq on chat_messages (author_id, client_id)
    where client_id is not null;
