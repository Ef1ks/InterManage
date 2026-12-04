-- Karta PLU ze zdjęcia etykiety (moduł plucard): zdjęcie z telefonu, odczyt AI (skład, producent, przechowywanie,
-- rodzaj towaru), artykuł wagowy (kod 24) z kartoteki i makro Karty PLU na komputerze sklepu, a po nim oczekujące
-- etykiety i ceny na kasy. Teksty są już oczyszczone (bez polskich liter i enterów) i przycięte do limitów wagi.
-- candidate_ids: propozycje artykułów z odczytu (pierwsza = wskazana przez AI). Wiersze zostają jako historia;
-- anulowanie to znacznik.
create table plu_card_requests (
    id                 uuid         primary key,
    store_id           uuid         not null references stores (id),
    photo_content_type varchar(40)  not null,
    photo              bytea        not null,
    label_name         varchar(200),
    composition        varchar(500),
    producer           varchar(100),
    storage            varchar(100),
    product_type       varchar(20)  not null,
    confidence         numeric(4, 3),
    candidate_ids      uuid[]       not null default '{}',
    product_id         uuid references products (id),
    macro_job_id       uuid references agent_macro_jobs (id),
    labels_job_id      uuid references agent_macro_jobs (id),
    sent_at            timestamptz,
    cancelled_at       timestamptz,
    cancelled_by       uuid references users (id),
    created_by         uuid         not null references users (id),
    created_at         timestamptz  not null
);

create index plu_card_requests_store_created on plu_card_requests (store_id, created_at desc);
create index plu_card_requests_macro_job on plu_card_requests (macro_job_id);
