-- Ostatnia zgłoszona wersja odtwarzacza makr (RetiloDo) na komputerze agenta. Stan komputera serwer trzyma w pamięci,
-- więc po restarcie (wdrożeniu) do pierwszego zgłoszenia nie wiedział, że sklep ma odtwarzacz: automat dostaw z bazy
-- pomijał wtedy bony z nowymi artykułami zamiast poczekać na komputer.
alter table store_agents add column player_version varchar(20);
