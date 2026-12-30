-- Refaktura bazy za kilka WZ z jednego dnia nie podaje numerów WZ, więc AI rozpoznaje ze zdjęcia, że pozycje dostawy są
-- na fakturze przypiętej już do innej dostawy.
alter table deliveries add column shared_invoice_id uuid references ksef_invoices (id);
