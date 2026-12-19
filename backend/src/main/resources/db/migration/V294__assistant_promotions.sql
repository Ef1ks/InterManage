-- Promocje z asystenta AI („załóż promocję”, od Kierownika w górę): jedno „Tak” = jedna operacja w Mercalys
-- (wspólny początek), artykuły z ceną i końcem w liniach. Stan jest w makrze (macro_job_id); failure: makro nie ruszyło.
-- margin_percent i last_purchase_price: marża od ostatniego zakupu z chwili zatwierdzenia, confirmed: osoba potwierdziła
-- ostrzeżenie (za niska albo nieznana marża, cena nie niższa od zwykłej). labels_file_id: cenówki po udanym makrze.
-- Anulowanie to znacznik.
create table promotion_requests (
    id             uuid primary key,
    store_id       uuid        not null references stores (id),
    start_date     date,
    macro_job_id   uuid references agent_macro_jobs (id),
    failure        varchar(500),
    labels_file_id uuid,
    created_by     uuid        not null references users (id),
    created_at     timestamptz not null,
    cancelled_by   uuid references users (id),
    cancelled_at   timestamptz
);

create index ix_promotion_requests_store on promotion_requests (store_id, created_at desc);
create index ix_promotion_requests_macro_job on promotion_requests (macro_job_id);

create table promotion_request_lines (
    id                  uuid primary key,
    request_id          uuid          not null references promotion_requests (id),
    position            integer       not null,
    proposal_id         uuid,
    itm8                varchar(13)   not null,
    ean                 varchar(14)   not null,
    name                varchar(255),
    price               numeric(7, 2) not null,
    date_to             date          not null,
    last_purchase_price numeric(12, 4),
    margin_percent      numeric(9, 2),
    confirmed           boolean       not null
);

create index ix_promotion_request_lines_request on promotion_request_lines (request_id, position);
create index ix_promotion_request_lines_proposal on promotion_request_lines (proposal_id);

-- promo_proposals: propozycje promocji (JSON), choice: pytanie z odpowiedziami do kliknięcia (JSON), answered: rodzaje
-- pytań, na które osoba odpowiedziała „Nie” (albo już załatwiła), po przecinku: nie wracają nad pole tekstu.
alter table assistant_messages
    add column promo_proposals text,
    add column choice          text,
    add column answered        varchar(100);
