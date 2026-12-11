-- Wierność, wersja z kategoriami pliku obrotów: do którego wiersza wierności (rejon z układu raportu portalu, np. "24"
-- albo "50-57,63,64") sklep liczy zakup od dostawców DDD z danej kategorii. Potrzebne tylko dla kategorii, której kody
-- nomenklatury obejmują kilka wierszy wierności (albo żaden); region_code puste = nie liczyć do wierności.
-- Jeden wiersz na sklep i kategorię, nadpisywany.
create table loyalty_category_targets (
    store_id    uuid        not null references stores (id),
    category_id uuid        not null references supplier_turnover_categories (id),
    region_code varchar(20),
    set_by      uuid references users (id) on delete set null,
    set_at      timestamptz not null default now(),
    primary key (store_id, category_id)
);
