-- Nowy wyrób z kalkulatora cen: kartoteka z kodem PLU założona od razu z kalkulacji bez artykułu. Po raporcie kartoteki
-- kalkulacja sama dostaje założony artykuł (calculation_linked_at), a zlecenie przestaje jej dotyczyć.
alter table new_articles
    add column calculation_id        uuid references price_calculations (id),
    add column calculation_linked_at timestamptz;

-- Kalkulacja zakłada naraz jedną kartotekę.
create unique index ux_new_articles_calculation on new_articles (calculation_id)
    where calculation_id is not null and cancelled_at is null and calculation_linked_at is null;

-- Wyrób na sztuki: ile sztuk wychodzi z 1 kg (PER_KG) albo z całego przepisu (PER_BATCH); pusta = wyrób na wagę.
-- Cena, też własna, dotyczy wtedy sztuki.
alter table price_calculations
    add column piece_count numeric(12, 3) check (piece_count > 0);

-- Kod 24 z kodem PLU na sztuki zamiast na wagę.
alter table new_articles
    add column by_piece boolean not null default false;
