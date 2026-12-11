-- Kontrola cen zakupów świeżych: nowy artykuł z faktury (szkic bez ITM8 do następnego importu kartoteki) też trafia
-- do tabeli, po EAN-ie; ITM8 bierzemy z kartoteki, gdy już jest.
alter table produce_lines alter column itm8 drop not null;
