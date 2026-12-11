-- Zakupy warzyw (i mięsa): nowsza dostawa tego samego artykułu zastępuje starszą pozycję bez zmienionej ceny.
alter table produce_lines add column superseded_at timestamptz;
create index produce_lines_open_itm8 on produce_lines (itm8) where changed_at is null and superseded_at is null;
