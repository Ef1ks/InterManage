-- Przyjęcie dostaw: dostawy gotowe do zamknięcia czekają w kolejce, a makro zamyka je razem co godzinę.
alter table deliveries add column close_queued_at timestamptz;
create index deliveries_close_queued_idx on deliveries (close_queued_at) where close_queued_at is not null;
