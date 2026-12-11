-- Dostawcy DDD sklepu: NIP-y z szablonu pliku obrotów z portalu (Obroty z dostawcami → „Uzupełnij plik obrotów”).
-- Szablon zawiera wszystkich dostawców DDD sklepu, więc każde wgranie dopisuje nowe NIP-y i odświeża znane. Z tej
-- listy liczymy obrót z dostawcami DDD do wierności (moduł loyalty).
create table ddd_supplier_nips (
    id         uuid primary key default gen_random_uuid(),
    store_id   uuid         not null references stores (id),
    nip        varchar(10)  not null,
    name       varchar(300) not null,
    month      date         not null, -- miesiąc szablonu, z którego NIP przyszedł ostatnio
    seen_at    timestamptz  not null default now(),
    constraint ddd_supplier_nips_uq unique (store_id, nip)
);
