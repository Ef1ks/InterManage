-- Rozliczenie zwrotu do dostawcy po ilościach: „Częściowo rozliczony”, gdy korekty z KSeF nie obejmują jeszcze całości.
-- status_automatic: stan ustawiony przez aplikację z korekt (ręcznego nie rusza), previous_status: do czego wraca po
-- odpięciu korekt, recheck: do przeliczenia przy odczycie (stare zwroty i korekty bez pobranego XML-a).
alter table supplier_returns
    drop constraint supplier_returns_status_check,
    add constraint supplier_returns_status_check check (status in
        ('NEW', 'REPORTED', 'IN_PROGRESS', 'ACCEPTED', 'PARTIAL', 'CORRECTED', 'REJECTED')),
    add column status_automatic boolean not null default false,
    add column previous_status varchar(20),
    add column recheck boolean not null default false;

-- Zwroty, które rozliczyło samo podpięcie korekty (bez sprawdzania ilości): do przeliczenia przy najbliższym odczycie.
update supplier_returns r
set status_automatic = true, recheck = true,
    previous_status = case split_part(last.detail, ' → ', 1)
        when 'Do zgłoszenia' then 'NEW'
        when 'Zgłoszony' then 'REPORTED'
        when 'W trakcie' then 'IN_PROGRESS'
        when 'Uznany' then 'ACCEPTED' end
from (select distinct on (return_id) return_id, detail from supplier_return_events
      where kind = 'STATUS' order by return_id, created_at desc) last
where last.return_id = r.id and r.status = 'CORRECTED' and last.detail like '%(podpięta korekta)';

-- Ilość do zwrotu można poprawić; 0 = artykułu nie oddajemy. Obok zostaje ilość z chwili utworzenia.
alter table supplier_return_lines add column original_quantity numeric(14, 3);
update supplier_return_lines set original_quantity = quantity;
alter table supplier_return_lines alter column original_quantity set not null;

-- Odpięcie bonu i korekty to znacznik: odpiętych ręcznie automat nie podpina z powrotem.
alter table supplier_return_documents
    add column removed_by uuid references users (id) on delete set null,
    add column removed_at timestamptz;
alter table supplier_return_invoices
    add column removed_by uuid references users (id) on delete set null,
    add column removed_at timestamptz;

-- Pozycja korekty z KSeF połączona ręcznie z artykułem zwrotu (kod na fakturze inny niż w sklepie albo go nie ma).
-- quantity: ilość podana ręcznie, pusta = z korekty.
create table supplier_return_invoice_lines (
    id           uuid primary key,
    return_id    uuid         not null references supplier_returns (id),
    invoice_id   uuid         not null references ksef_invoices (id),
    line_id      uuid         not null references supplier_return_lines (id),
    position_key text         not null,
    quantity     numeric(14, 3),
    created_by   uuid references users (id) on delete set null,
    created_at   timestamptz  not null,
    removed_by   uuid references users (id) on delete set null,
    removed_at   timestamptz
);

create unique index supplier_return_invoice_lines_active
    on supplier_return_invoice_lines (return_id, invoice_id, position_key) where removed_at is null;
