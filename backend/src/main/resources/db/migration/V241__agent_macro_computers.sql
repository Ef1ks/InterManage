-- Komputer, na którym sklep chce mieć dany rodzaj makra (agent_id pusty albo brak wiersza: wybiera serwer,
-- najpierw preferowany komputer).
create table store_agent_macro_computers (
    id         uuid primary key default gen_random_uuid(),
    store_id   uuid        not null references stores (id),
    kind       varchar(40) not null,
    agent_id   uuid references store_agents (id),
    updated_by uuid references users (id),
    updated_at timestamptz not null,
    constraint store_agent_macro_computers_key unique (store_id, kind)
);
