-- Kontrola cen zakupów świeżych: cała dostawa zaakceptowana bez zmiany cen znika z tabeli (z możliwością przywrócenia).
alter table produce_batches add column accepted_at timestamptz;
alter table produce_batches add column accepted_by uuid references users (id);
