-- Zapowiedzi gazetki warzyw z listy IMC w SOWA (portal Grupy Muszkieterów): formularze zamówień promocyjnych wiszą tam
-- 2-3 tygodnie przed startem, a plik „UTRZYMYWANIE CEN” przychodzi dopiero dzień lub dwa przed nim.

-- SOWA ma własne konto sklepu, osobne od konta portalu (pdv_<nr>). Puste = sklep nie pobiera zapowiedzi.
alter table portal_accounts
    add column sowa_login    varchar(100),
    add column sowa_password text;

-- Formularz z listy, wspólny dla wszystkich sklepów. source_key: numer i skrót tytułu, więc formularz ze zmienionym
-- tytułem (datami) wczytuje się od nowa, a poprzedni dostaje replaced_at.
create table produce_leaflet_forms (
    id            uuid primary key,
    source_key    varchar(60)  not null unique,
    portal_number integer      not null,
    title         varchar(400) not null,
    valid_from    date         not null,
    valid_to      date         not null,
    order_until   timestamp,             -- do kiedy sklep może złożyć zamówienie w IMC
    deliveries    date[]       not null, -- dni rozrzutów, czyli dostaw
    first_seen_at timestamptz  not null,
    last_seen_at  timestamptz  not null,
    read_at       timestamptz,           -- puste = PDF jeszcze nieodczytany
    replaced_at   timestamptz
);

create index produce_leaflet_forms_valid on produce_leaflet_forms (valid_to) where replaced_at is null;

-- Artykuł z PDF-a. code to przyszły kod centrali (UVC), którego nie ma jeszcze w kartotece, więc łączymy po nazwie:
-- z rodzajem kalendarza sezonowości i z nazwami naszych artykułów (klucze z produce_kind_names).
create table produce_leaflet_lines (
    id         uuid primary key,
    form_id    uuid           not null references produce_leaflet_forms (id),
    line_no    integer        not null,
    code       varchar(20),
    name       varchar(200)   not null,
    pack       varchar(60),
    base_price numeric(10, 2),
    sale_price numeric(10, 2),
    card_price numeric(10, 2), -- cena z kartą, gdy formularz ją zapowiada
    shelf_code varchar(20),    -- kod, na którym sklepy mają sprzedawać
    kind_id    uuid references produce_kinds (id),
    name_keys  varchar(255)[] not null,
    edited_by  uuid references users (id) on delete set null,
    edited_at  timestamptz
);

create index produce_leaflet_lines_form on produce_leaflet_lines (form_id);
