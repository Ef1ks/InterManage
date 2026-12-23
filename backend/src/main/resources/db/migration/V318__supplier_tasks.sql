-- Lista „zadanie - dostawca” od właściciela (rejon, nazwa zadania, numer dostawcy w portalu, NIP), wspólna dla
-- wszystkich sklepów. Obowiązuje najnowsza bez znacznika usunięcia, więc usunięcie nowej przywraca poprzednią.
create table supplier_task_lists (
    id         uuid primary key default gen_random_uuid(),
    file_name  varchar(255) not null,
    created_by uuid references users (id) on delete set null,
    created_at timestamptz  not null,
    deleted_by uuid references users (id) on delete set null,
    deleted_at timestamptz
);

create table supplier_tasks (
    id              uuid primary key default gen_random_uuid(),
    list_id         uuid         not null references supplier_task_lists (id) on delete cascade,
    position        integer      not null,
    region_code     varchar(2)   not null,
    task_name       varchar(200) not null,
    supplier_number varchar(20)  not null,
    supplier_name   varchar(200) not null,
    nip             varchar(10)  not null
);

create index supplier_tasks_list_idx on supplier_tasks (list_id, position);

-- Zakup dostawcy w nomenklaturze spoza jego rejonów z listy: do którego zadania go doliczyć (supplier_number i
-- task_name) albo „nie liczyć” (oba null). Wspólne dla sklepów; usunięcie to znacznik.
create table supplier_task_answers (
    id              uuid primary key default gen_random_uuid(),
    nip             varchar(10)  not null,
    supplier_name   varchar(200) not null,
    -- Rejon, a gdy rejon ma u dostawcy kilka zadań: rodzina (4 cyfry); '' = linie bez nomenklatury.
    code            varchar(4)   not null,
    supplier_number varchar(20),
    task_name       varchar(200),
    created_by      uuid references users (id) on delete set null,
    created_at      timestamptz  not null,
    deleted_by      uuid references users (id) on delete set null,
    deleted_at      timestamptz,
    constraint supplier_task_answers_target check ((supplier_number is null) = (task_name is null))
);

create unique index supplier_task_answers_active_idx on supplier_task_answers (nip, code) where deleted_at is null;
