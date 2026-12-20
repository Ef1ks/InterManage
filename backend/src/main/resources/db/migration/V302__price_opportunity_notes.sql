-- Okazje cenowe: uzasadnienie AI artykułu raportu (dlaczego podnieść cenę albo kupić taniej). Klucz to skrót faktów
-- wysłanych do modelu (facts_hash), więc te same fakty nie idą do modelu drugi raz, a zmiana ceny, dowodu albo
-- wyraźna zmiana sprzedaży daje nowe uzasadnienie. Dane techniczne (pamięć odpowiedzi modelu), bez usuwania.
create table price_opportunity_notes (
    id          uuid primary key,
    store_id    uuid         not null references stores (id),
    itm8        varchar(13)  not null,
    facts_hash  varchar(64)  not null,
    why         varchar(400) not null,
    caution     varchar(200),
    confidence  varchar(10)  not null,
    created_at  timestamptz  not null,
    constraint uq_price_opportunity_notes unique (store_id, facts_hash)
);
