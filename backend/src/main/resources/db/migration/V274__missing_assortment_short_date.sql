-- Brakujący asortyment: kategoria „Krótki termin” liczy się sama z rotacji, a ręczne przeniesienie artykułu do niej albo
-- z niej to przypisanie bez kategorii z short_date (true = krótki termin, false = zwykły artykuł). Obowiązuje do
-- dostawy po dniu przeniesienia, po której rotacja liczy się od nowa.
alter table missing_assortment_assignments alter column category_id drop not null;
alter table missing_assortment_assignments add column short_date boolean;
alter table missing_assortment_assignments add constraint missing_assortment_assignments_target_ck
    check ((category_id is null) <> (short_date is null));
