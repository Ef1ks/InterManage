-- Dokument dostawy z bazy zakończony: oznaczony ręcznie (completed_by) albo po zamknięciu wszystkich zamówień bonu przez
-- makro (bez osoby). Zakończony nie czeka na wczytanie, a makra „Wprowadź dostawę” go nie ruszają.
alter table base_deliveries add column completed_at timestamptz;
alter table base_deliveries add column completed_by uuid references users (id);

-- Bony, których wszystkie zamówienia makro już zakończyło.
update base_deliveries d
set completed_at = closed.at
from (select store_id, bon_number, max(closed_at) as at
      from base_delivery_orders
      where replaced_at is null
      group by store_id, bon_number
      having bool_and(closed_at is not null)) closed
where d.store_id = closed.store_id and d.number = closed.bon_number and d.replaced_at is null;
