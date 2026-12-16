-- Pozycje faktur KSeF do wyszukiwania (Ustaw promocje → Z faktury): z XML, w każdej linii nazwa, tabulator i kody
-- pozycji (GTIN, indeks, kody z dodatkowego opisu). Tabela powstaje pusta: faktury z XML w bazie uzupełnia po starcie
-- KsefInvoiceItemTextService w tle, a nowe KsefCorrectedInvoiceService.readXml.
create table ksef_invoice_item_texts (
    invoice_id uuid primary key references ksef_invoices (id) on delete cascade,
    content    text not null
);

-- To samo wyrażenie co plain() w KsefInvoiceSearch (jak w V244); musi zostać identyczne.
create index ksef_invoice_item_texts_content_trgm on ksef_invoice_item_texts
    using gin (translate(lower(content), 'ąćęłńóśźż', 'acelnoszz') gin_trgm_ops);
