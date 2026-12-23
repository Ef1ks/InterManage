-- MM przygotowana w aplikacji (asystent AI): szkic z odczytanego skanu formularza zamówienia albo z kodów od osoby,
-- po „Utwórz MM” plik protokołu, który makro wczytuje w Mercalys i drukuje. REVERSAL = wycofanie albo poprawa
-- wcześniejszej MM: linie to zmiany ilości ze znakiem. Szkic jest w bazie, bo asystent nie widzi zdjęć z wcześniejszych
-- pytań. Odrzucenie szkicu i anulowanie = znacznik.
create table transfer_notes (
    id                  uuid primary key,
    store_id            uuid          not null references stores (id),
    kind                varchar(20)   not null,
    -- Sklep, dla którego jest MM; bez konta w aplikacji sama nazwa.
    target_store_id     uuid          references stores (id),
    target_name         varchar(255),
    deli_order_id       uuid          references deli_orders (id),
    delivery_date       date,
    -- Co wycofujemy albo poprawiamy: MM z aplikacji albo dokument z raportu.
    source_note_id      uuid          references transfer_notes (id),
    source_document_id  uuid          references documents (id),
    source_number       varchar(60),
    file_name           varchar(120),
    copies              integer,
    macro_job_id        uuid          references agent_macro_jobs (id),
    failure             varchar(500),
    -- Dlaczego zamówienie nie zostało (w całości) zrealizowane razem z MM.
    order_message       varchar(500),
    -- Dokument MM z raportu, rozpoznany po artykułach i ilościach.
    document_id         uuid          references documents (id),
    document_number     varchar(60),
    created_by          uuid          not null references users (id),
    created_at          timestamptz   not null,
    approved_by         uuid          references users (id),
    approved_at         timestamptz,
    cancelled_by        uuid          references users (id),
    cancelled_at        timestamptz
);

create index ix_transfer_notes_store on transfer_notes (store_id, created_at desc);
create index ix_transfer_notes_order on transfer_notes (deli_order_id) where deli_order_id is not null;

create table transfer_note_lines (
    id                uuid primary key,
    note_id           uuid          not null references transfer_notes (id),
    position          integer       not null,
    source            varchar(20)   not null,
    order_item_id     uuid          references deli_order_items (id),
    -- Pusty artykuł = nierozpoznany, osoba wybiera go z candidates albo wpisuje kod.
    itm8              varchar(13),
    ean               varchar(14),
    name              varchar(255),
    unit              varchar(20),
    ordered_quantity  numeric(10, 3),
    -- Pusta = na formularzu nie wpisano ilości (nie wchodzi do MM). Ujemna tylko przy REVERSAL.
    quantity          numeric(10, 3),
    unit_net          numeric(14, 4),
    vat_percent       numeric(5, 2),
    read_name         varchar(255),
    read_note         varchar(500),
    candidates        text,
    removed_at        timestamptz
);

create index ix_transfer_note_lines_note on transfer_note_lines (note_id, position);

-- MM przy odpowiedzi asystenta (JSON: id szkiców i czy otworzyć listę MM).
alter table assistant_messages add column transfer_notes text;
