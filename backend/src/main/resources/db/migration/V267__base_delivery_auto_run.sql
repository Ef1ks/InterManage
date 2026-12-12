-- Dostawa z bazy wprowadzana sama po pobraniu z portalu: kolejka sklepu (po jednej naraz) i nowe etapy przebiegu
-- (nowe artykuły CADBEZP, plik dostawy, gdy w Obsłudze BL bazy nie ma bonu).
alter table base_delivery_runs add column auto boolean not null default false;
-- Pliki z kolejki agenta, na które przebieg czeka (CADBEZP do wczytania makrem albo plik dostawy do zapisu).
alter table base_delivery_runs add column waiting_files uuid[] not null default '{}';
-- Plik dostawy powstaje raz na przebieg: drugi brak bonu w Obsłudze BL bazy zatrzymuje przebieg.
alter table base_delivery_runs add column note_files_sent boolean not null default false;
create index base_delivery_runs_running on base_delivery_runs (store_id) where status = 'RUNNING';

-- Bon pobrany w tle przy włączonym automacie czeka w kolejce sklepu; pominięty dostaje opis i wypada z kolejki.
alter table base_delivery_portal_fetches add column auto_run_at timestamptz;
alter table base_delivery_portal_fetches add column auto_note varchar(500);
create index base_delivery_portal_fetches_auto on base_delivery_portal_fetches (store_id, fetched_at) where auto_run_at is not null;
