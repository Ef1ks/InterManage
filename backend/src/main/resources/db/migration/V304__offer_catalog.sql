-- Zamawiacz z ofert hurtowni. Towar hurtowni jest w bazie raz (offer_products), a codzienny plik tylko odświeża jego
-- cenę i aktywność i dopisuje nowe towary. Pozycji plików (supplier_offer_lines) już nie zapisujemy: zostają dawne,
-- a z ostatniej oferty każdej hurtowni po starcie powstaje katalog (component/OfferCatalogUpdater).
create sequence offer_products_seq increment by 50;

create table offer_products (
    id                 bigint primary key,
    sender_id          uuid           not null references offer_senders (id),
    -- EAN bez zer wiodących, bez EAN-u "nr:" + numer hurtowni albo "nazwa:" + nazwa.
    item_key           varchar(520)   not null,
    ean                varchar(20),
    supplier_code      varchar(40),
    name               varchar(500)   not null,
    vat_rate           numeric(5, 2),
    unit               varchar(20),
    net_price          numeric(12, 4),
    pack_size          numeric(12, 3),
    sale_price_gross   numeric(12, 2),
    deposit            boolean        not null,
    -- Jest w najnowszej ofercie hurtowni; nieaktywne się nie pokazują, ale zostają.
    active             boolean        not null,
    first_offer_id     uuid           not null references supplier_offers (id),
    previous_net_price numeric(12, 4),
    price_changed_at   timestamptz,
    created_at         timestamptz    not null,
    deactivated_at     timestamptz,
    -- Podrodzina: CATALOG = najczęstsza w kartotekach sklepów, AI = dopasowana przez model.
    subfamily_code     varchar(6),
    subfamily_source   varchar(10),
    ai_checked_at      timestamptz,
    constraint uq_offer_products_key unique (sender_id, item_key),
    constraint ck_offer_products_source check (subfamily_source in ('CATALOG', 'AI'))
);

create index ix_offer_products_active on offer_products (sender_id) where active;

-- Dawne ceny: wiersz tylko przy zmianie ceny, z dniem, do którego obowiązywała.
create sequence offer_product_prices_seq increment by 50;

create table offer_product_prices (
    id         bigint primary key,
    product_id bigint         not null references offer_products (id),
    net_price  numeric(12, 4),
    valid_until timestamptz   not null
);

create index ix_offer_product_prices_product on offer_product_prices (product_id, valid_until desc);

alter table supplier_offers
    -- Oferta wczytana do katalogu: ile towarów doszło, ile zniknęło i ile zmieniło cenę.
    add column applied_at          timestamptz,
    add column new_count           integer,
    add column deactivated_count   integer,
    add column price_changed_count integer,
    -- Plik dużo krótszy niż katalog (np. urwany): ceny wchodzą, ale niczego nie wyłącza.
    add column partial             boolean not null default false;

-- Progi zamawiacza; sklep bez wiersza ma domyślne 15% i 20%.
create table offer_store_settings (
    store_id              uuid primary key references stores (id),
    base_discount_percent numeric(5, 2) not null,
    deal_percent          numeric(5, 2) not null,
    updated_by            uuid references users (id),
    updated_at            timestamptz   not null
);

-- Zamówienie u hurtowni potwierdzone jako złożone. Usunięcie = znacznik.
create table offer_orders (
    id          uuid primary key,
    store_id    uuid           not null references stores (id),
    sender_id   uuid           not null references offer_senders (id),
    sender_name varchar(300)   not null,
    ordered_at  timestamptz    not null,
    ordered_by  uuid references users (id),
    line_count  integer        not null,
    net_total   numeric(14, 2) not null,
    gross_total numeric(14, 2) not null,
    deleted_by  uuid references users (id),
    deleted_at  timestamptz
);

create index ix_offer_orders_store on offer_orders (store_id, ordered_at desc);

-- Pozycja z ceną z chwili złożenia.
create sequence offer_order_lines_seq increment by 50;

create table offer_order_lines (
    id            bigint primary key,
    order_id      uuid           not null references offer_orders (id),
    product_id    bigint         not null references offer_products (id),
    position      integer        not null,
    name          varchar(500)   not null,
    ean           varchar(20),
    supplier_code varchar(40),
    unit          varchar(20),
    pack_size     numeric(12, 3),
    vat_rate      numeric(5, 2),
    net_price     numeric(12, 4),
    quantity      numeric(12, 3) not null
);

create index ix_offer_order_lines_order on offer_order_lines (order_id, position);
