-- Linie dokumentów, których zabrakło w nowszym raporcie z tym samym dokumentem (Mercalys przenumerował linie albo
-- usunął pozycję). Raport ma zawsze cały dokument, więc taka linia już nie obowiązuje; dotąd zostawała w
-- document_lines i dublowała artykuł (PZ 1103300 w 10023: 18 linii zamiast 13). Linia przechodzi tu w całości,
-- z importem, który ją zastąpił, więc nic nie przepada; gdy wróci w kolejnym raporcie, import doda ją od nowa.
create table document_lines_replaced (
    id                  uuid primary key,
    document_id         uuid           not null references documents (id),
    line_number         integer        not null,
    nomenclature_code   varchar(30),
    nomenclature_name   varchar(60),
    itm8                varchar(13)    not null,
    ean                 varchar(14),
    name                varchar(100),
    brand               varchar(50),
    unit                varchar(20),
    quantity            numeric(14, 3) not null,
    purchase_price      numeric(14, 4),
    sale_price_current  numeric(14, 4),
    sale_price_document numeric(14, 4),
    purchase_value      numeric(16, 4),
    sale_value_gross    numeric(16, 4),
    sale_value_net      numeric(16, 4),
    vat_rate            smallint,
    vat_value           numeric(16, 4),
    margin_value        numeric(16, 4),
    margin_percent      numeric(12, 2),
    supplier_code       varchar(10),
    supplier_name       varchar(100),
    replaced_at         timestamptz    not null default now(),
    replaced_import_id  uuid           not null references document_imports (id)
);

create index document_lines_replaced_document_idx on document_lines_replaced (document_id);
