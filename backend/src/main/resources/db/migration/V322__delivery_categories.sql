-- Kategoria dostawy z Przyjęcia dostaw: STANDARD idzie do wprowadzania, COST (kosztowe), FREE (gratis) i BASE (baza)
-- mają własne zakładki i automat ich nie rusza.
alter table deliveries add column category varchar(20) not null default 'STANDARD';
