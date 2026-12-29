-- Powolny komputer sklepu (np. maszyna wirtualna): makra czekają na nim na okna, strony i pliki dłużej.
alter table store_agents
    add column slow boolean not null default false;
