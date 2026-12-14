-- Dostawca „z faktur” (piekarnia: WZ codziennie, faktura zbiorcza do KSeF): jego faktura sama tworzy dostawę do
-- potwierdzenia, bez zgłoszenia z telefonu, a artykuły po wprowadzeniu czekają na ceny w Kontroli cen zakupów świeżych.
alter table intake_supplier_settings
    add column invoice_deliveries boolean not null default false,
    add column invoice_deliveries_since timestamptz;

-- Partia Kontroli cen z takiej faktury: wszystkie artykuły, nie tylko warzywa i mięso z lady.
alter table produce_batches
    add column all_articles boolean not null default false;
