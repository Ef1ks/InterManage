-- Plik obrotów z portalu liczy dostawcę w jego kolumnie, nie linie po nomenklaturze: Merkury ma cały zakup
-- w „zdrowej żywności”, także rejony 03 i 55, a Sokołów w „Mięsie czerwonym” tylko rejon 24, bez garmażu.
-- Odpowiedź dla pary dostawca (NIP) + kod nomenklatury: kolumna (category_id) albo „nie liczyć” (category_id null).
-- Zapisana przy uzupełnianiu pliku (ANSWER) albo wyliczona z poprawnego pliku z portalu (PORTAL_FILE). Wspólna dla
-- aplikacji jak kategorie; usunięcie to znacznik.
create table supplier_turnover_rules (
    id            uuid primary key default gen_random_uuid(),
    nip           varchar(10)  not null,
    supplier_name varchar(200) not null,
    -- Kod kategorii z Ustawień, który pasuje do linii (2, 4 albo 6 cyfr), a dla linii bez kategorii jej rejon;
    -- '' = linie bez nomenklatury.
    code          varchar(6)   not null,
    category_id   uuid references supplier_turnover_categories (id),
    source        varchar(16)  not null,
    -- Miesiąc pliku, przy którym zapisano odpowiedź.
    source_month  date,
    created_by    uuid references users (id) on delete set null,
    created_at    timestamptz  not null,
    deleted_by    uuid references users (id) on delete set null,
    deleted_at    timestamptz
);

create unique index supplier_turnover_rules_active_idx on supplier_turnover_rules (nip, code) where deleted_at is null;
