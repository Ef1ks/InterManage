-- Przyjęcie dostaw, kroki 2-5: dopasowanie do faktury KSeF, wprowadzenie przez serwer (podgląd zmian, plik XML,
-- zmiana cen, zamknięcie dostawy makrem), przyjęcia warzyw i mięsa, ustawienia automatu i SLA.

alter table deliveries
    -- Faktura KSeF tej dostawy; dopasowana sama (invoice_linked_by pusty) albo wskazana ręcznie.
    add column ksef_invoice_id uuid references ksef_invoices (id),
    add column invoice_linked_by uuid references users (id),
    add column invoice_linked_at timestamptz,
    -- Korekta faktury (dostawa z rozbieżnością „korekta”), dopasowana sama.
    add column correction_invoice_id uuid references ksef_invoices (id),
    -- PREVIEW, SAVING, CLOSING, ENTERED, FAILED, MANUAL; pusty = jeszcze nie wprowadzana.
    add column entry_state varchar(20),
    add column entry_error varchar(1000),
    -- Podgląd zmian (JSON), ten sam, który zatwierdza człowiek.
    add column entry_proposal text,
    add column entry_started_by uuid references users (id),
    add column entry_started_at timestamptz,
    add column entered_at timestamptz,
    -- Ile propozycji człowiek zmienił w podglądzie (trafność automatu dla dostawcy).
    add column entry_edits integer,
    add column entry_auto boolean not null default false,
    add column xml_queue_item_id uuid,
    -- Agent zapisał plik XML (dalej plik nowych artykułów, jeśli są, i zamknięcie dostawy).
    add column xml_saved_at timestamptz,
    add column product_file_item_id uuid,
    add column price_file_id uuid,
    add column close_job_id uuid,
    add column sla_notified_at timestamptz;

create index deliveries_invoice on deliveries (ksef_invoice_id);
create index deliveries_xml_queue on deliveries (xml_queue_item_id);
create index deliveries_close_job on deliveries (close_job_id);

-- Ustawienia automatu przyjęć w sklepie.
create table intake_store_settings (
    store_id uuid primary key references stores (id),
    -- Po tylu godzinach od zgłoszenia niewprowadzona dostawa daje powiadomienie.
    sla_hours integer not null default 24,
    -- Cena zakupu niższa o tyle procent od poprzedniej = do weryfikacji.
    price_drop_percent numeric(5, 2) not null default 30,
    -- Marża poniżej tego progu przy warzywach i mięsie = powiadomienie przypisanego pracownika.
    fresh_margin_alert numeric(5, 2) not null default 15,
    updated_by uuid references users (id),
    updated_at timestamptz not null
);

-- Ustawienia dostawcy: warzywa i mięso (ceny ustala pracownik działu), automat bez akceptacji.
create table intake_supplier_settings (
    id uuid primary key,
    store_id uuid not null references stores (id),
    supplier_id uuid not null references suppliers (id),
    fresh boolean not null default false,
    assignee_id uuid references users (id),
    -- Pusty = próg sklepu.
    margin_alert numeric(5, 2),
    auto_entry boolean not null default false,
    updated_by uuid references users (id),
    updated_at timestamptz not null,
    unique (store_id, supplier_id)
);

-- Pozycje przyjęć warzyw i mięsa do ustawienia ceny przez pracownika działu.
create table intake_fresh_prices (
    id uuid primary key,
    store_id uuid not null references stores (id),
    delivery_id uuid not null references deliveries (id),
    product_id uuid not null references products (id),
    purchase_price numeric(14, 4) not null,
    vat_percent numeric(5, 2),
    sale_price_before numeric(12, 2),
    margin_before numeric(7, 2),
    -- OPEN, CHANGED (nowa cena), KEPT (cena zostaje); zmiana to znacznik osoby i czasu.
    status varchar(20) not null,
    new_sale_price numeric(12, 2),
    done_by uuid references users (id),
    done_at timestamptz,
    alerted boolean not null default false,
    created_at timestamptz not null
);

create index intake_fresh_prices_open on intake_fresh_prices (store_id, status, created_at desc);
