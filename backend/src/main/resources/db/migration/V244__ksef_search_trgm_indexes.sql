-- Wyszukiwarka faktur KSeF (KsefInvoiceSearch): słowo trafia też w numery WZ faktury i w numer albo numer KSeF faktury
-- korygowanej. Te podzapytania przeglądały wszystkie numery WZ (29 tys.) i wszystkie faktury korygowane (95 tys., ok.
-- 0,2 s na słowo, a lista robi dwa zapytania). Indeksy trigramowe na tym samym wyrażeniu co plain() w wyszukiwarce
-- (małe litery bez polskich znaków) pozwalają na like '%słowo%' od 3 znaków. Wyrażenie musi zostać identyczne.
create index ksef_invoice_corrected_number_trgm on ksef_invoice_corrected
    using gin (translate(lower(invoice_number), 'ąćęłńóśźż', 'acelnoszz') gin_trgm_ops);
create index ksef_invoice_corrected_ksef_number_trgm on ksef_invoice_corrected
    using gin (translate(lower(ksef_number), 'ąćęłńóśźż', 'acelnoszz') gin_trgm_ops);
create index ksef_invoice_delivery_notes_number_trgm on ksef_invoice_delivery_notes
    using gin (translate(lower(number), 'ąćęłńóśźż', 'acelnoszz') gin_trgm_ops);
