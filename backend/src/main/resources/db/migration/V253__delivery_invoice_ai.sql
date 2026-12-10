-- Wybór faktury dostawy przez AI ze zdjęcia WZ, gdy numer i data nie wystarczą (kilka dostaw od jednego dostawcy).
-- invoice_ai_key: zdjęcie i faktury, o które już pytano (to samo nie idzie do modelu drugi raz),
-- invoice_ai_reason: uzasadnienie modelu, invoice_picked_by_ai: faktura przypięta przez AI.
alter table deliveries
    add column invoice_ai_key varchar(64),
    add column invoice_ai_reason varchar(500),
    add column invoice_picked_by_ai boolean not null default false;
