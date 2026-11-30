-- Receptura rzeźni i kalkulacja ceny to jedno: receptura ma marżę, VAT, własną cenę i koszt pracy, a gdy jej wyrób
-- jest przypięty do artykułu z kartoteki, sama prowadzi kalkulację w Kalkulatorze cen (price_calculations.recipe_id).
-- Koszt pracy (opcjonalny, w kalkulacjach garmażu i w recepturach): czas w minutach na partię (przy składzie na 1 kg:
-- na 1 kg) razy stawka zł za godzinę; doliczany do kosztu przed marżą.

alter table price_calculations
    add column recipe_id    uuid references deli_recipes (id),
    add column labor_minutes int check (labor_minutes > 0),
    add column labor_rate   numeric(10, 2) check (labor_rate > 0);

create unique index price_calculations_recipe_uq on price_calculations (recipe_id)
    where recipe_id is not null and deleted_at is null;

alter table deli_recipes
    add column vat_rate              smallint not null default 5 check (vat_rate in (0, 5, 8, 23)),
    add column target_markup_percent numeric(5, 2) check (target_markup_percent > 0),
    add column manual_price          numeric(10, 2) check (manual_price > 0),
    add column labor_minutes         int check (labor_minutes > 0),
    add column labor_rate            numeric(10, 2) check (labor_rate > 0);
