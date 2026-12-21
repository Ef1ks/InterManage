-- Zakup mięsa: odczyt zdjęć WZ w tle (telefon wysyła zdjęcie i od razu robi następne) i ustawienia modułu.

-- Odczyt w tle: READING (AI czyta), DONE (gotowy do sprawdzenia), FAILED (do ponowienia). Skany sprzed tej zmiany
-- i odczyty od razu z przeglądarki mają DONE bez result, więc nie trafiają do kolejki.
alter table meat_delivery_scans
    add column status       varchar(10) not null default 'DONE',
    -- MeatScanResult w JSON: odczyt czeka na sprawdzenie i zapis dokumentu.
    add column result       text,
    add column error        varchar(500),
    add column read_at      timestamptz,
    -- Odrzucony z kolejki (znacznik, „Przywróć” go zdejmuje).
    add column dismissed_at timestamptz,
    add column dismissed_by uuid references users (id) on delete set null;

alter table meat_delivery_scans
    add constraint meat_delivery_scans_status_check check (status in ('READING', 'DONE', 'FAILED'));

create index meat_delivery_scans_queue_idx on meat_delivery_scans (store_id, created_by, created_at)
    where result is not null or status <> 'DONE';

-- Ustawienia zakupu mięsa sklepu (wiersz na sklep, sama konfiguracja, więc nadpisywany).
create table meat_purchase_settings (
    store_id                uuid primary key references stores (id),
    -- Rozmowa czatu (grupa albo czat sklepu), na którą idzie informacja o przesłanym WZ; puste = bez informacji.
    notify_conversation_id  uuid references chat_conversations (id),
    updated_by              uuid references users (id) on delete set null,
    updated_at              timestamptz not null
);
