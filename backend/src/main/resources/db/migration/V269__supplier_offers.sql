-- Poczta przychodząca (skrzynka IMAP, np. oferty@…): każdy mail raz, po Message-ID, z całą treścią, żeby po poprawce
-- odczytu dało się go wczytać jeszcze raz. handler = moduł, który go przyjął (OFFER), pusto = żaden go nie rozpoznał.
create table inbound_mails (
    id            uuid primary key,
    mailbox       varchar(320)  not null,
    message_id    varchar(998)  not null,
    from_address  varchar(320),
    from_name     varchar(300),
    subject       varchar(1000),
    sent_at       timestamptz,
    fetched_at    timestamptz   not null,
    raw           bytea         not null,
    -- Nazwy załączników po przecinku (np. lista nieznanych nadawców z plikiem .txt bez czytania treści).
    attachment_names varchar(2000),
    handler       varchar(40),
    processed_at  timestamptz,
    error         varchar(2000),
    constraint uq_inbound_mails_message unique (mailbox, message_id)
);

create index ix_inbound_mails_fetched on inbound_mails (fetched_at desc);

-- Adresy hurtowni, od których wczytujemy oferty: pełny adres albo cała domena (@hurtownia.pl). Usunięcie = znacznik.
create table offer_senders (
    id          uuid primary key,
    address     varchar(320)  not null,
    name        varchar(200)  not null,
    created_by  uuid references users (id),
    created_at  timestamptz   not null,
    deleted_by  uuid references users (id),
    deleted_at  timestamptz
);

create unique index uq_offer_senders_address on offer_senders (address) where deleted_at is null;

-- Oferta hurtowni z załącznika maila (jedna na plik). Wspólna dla firmy: z kartoteką sklepu łączy ją dopiero odczyt.
-- replaced_at: oferta zastąpiona ponownym wczytaniem tego samego maila (zostaje jako historia).
create table supplier_offers (
    id            uuid primary key,
    mail_id       uuid          not null references inbound_mails (id),
    sender_id     uuid          not null references offer_senders (id),
    file_name     varchar(300)  not null,
    sender_name   varchar(300),
    sender_email  varchar(320),
    offered_at    timestamptz   not null,
    line_count    integer       not null,
    created_at    timestamptz   not null,
    replaced_at   timestamptz
);

create index ix_supplier_offers_offered on supplier_offers (offered_at desc) where replaced_at is null;
create index ix_supplier_offers_sender on supplier_offers (sender_id, offered_at desc);

create sequence supplier_offer_lines_seq increment by 50;

create table supplier_offer_lines (
    id               bigint primary key,
    offer_id         uuid           not null references supplier_offers (id),
    position         integer        not null,
    name             varchar(500)   not null,
    ean              varchar(20),
    supplier_code    varchar(40),
    vat_rate         numeric(5, 2),
    unit             varchar(20),
    net_price        numeric(12, 4),
    pack_size        numeric(12, 3),
    sale_price_gross numeric(12, 2),
    deposit          boolean        not null
);

create index ix_supplier_offer_lines_offer on supplier_offer_lines (offer_id, position);
create index ix_supplier_offer_lines_ean on supplier_offer_lines (ean);

-- Zdjęcia produktów po kodzie (EAN tak, jak go zna portal): wynik sprawdzenia zostaje po restarcie, więc lista
-- z setkami pozycji nie pyta portalu za każdym razem. url pusty = zdjęcia nie było (sprawdzane ponownie po czasie).
create table product_photos (
    code           varchar(14)   primary key,
    url            varchar(500),
    thumbnail_url  varchar(500),
    checked_at     timestamptz   not null
);
