-- Kod EAN do dopięcia artykułowi w Mercalys (np. nowy smak w artykule MIX, którego kasa nie czyta). Zlecenie zatwierdza
-- osoba; dopięcie widać w następnym raporcie multikodów albo po oznaczeniu jako zrobione ręcznie. Anulowanie = znacznik.
create table product_code_links (
    id            uuid primary key,
    store_id      uuid          not null references stores (id),
    itm8          varchar(13)   not null,
    -- 13 cyfr, krótszy kod dopełniony zerami jak w kartotece.
    ean           varchar(13)   not null,
    -- Nazwa artykułu z kartoteki w chwili zlecenia.
    name          varchar(255),
    created_by    uuid          references users (id),
    created_at    timestamptz   not null,
    -- Oznaczone jako dopięte ręcznie w Mercalys.
    done_by       uuid          references users (id),
    done_at       timestamptz,
    cancelled_by  uuid          references users (id),
    cancelled_at  timestamptz
);

create index ix_product_code_links_store on product_code_links (store_id, created_at desc) where cancelled_at is null;
-- Jeden kod czeka najwyżej na jeden artykuł.
create unique index ux_product_code_links_waiting on product_code_links (store_id, ean)
    where cancelled_at is null and done_at is null;

-- Zdjęcia produktów przy pytaniu do asystenta: plik w prywatnym R2 (storage_key) albo w bazie (content), do tego odczyt
-- modelu (marka, nazwa, kody), który zastępuje zdjęcie w dalszej rozmowie.
create table assistant_photos (
    id            uuid primary key,
    message_id    uuid          not null references assistant_messages (id),
    position      integer       not null,
    content_type  varchar(50)   not null,
    size_bytes    integer       not null,
    storage_key   varchar(300),
    content       bytea,
    reading       text,
    created_at    timestamptz   not null
);

create index ix_assistant_photos_message on assistant_photos (message_id, position);

-- Propozycje dopięcia kodu przy odpowiedzi (JSON: artykuł i EAN), do zatwierdzenia przyciskiem.
alter table assistant_messages add column code_proposals text;
