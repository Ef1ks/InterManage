-- Przyjęcie dostaw: makro kaucji (karty artykułów dostawy) między plikiem nowych artykułów a zamknięciem dostawy.
alter table deliveries add column deposit_job_id uuid;
create index deliveries_deposit_job_idx on deliveries (deposit_job_id) where deposit_job_id is not null;
