-- Naprawa karty z asystenta ustawia też „Rodzaj sprz.”: 2 = tradycyjny (towar na wagę). Puste = makro go nie sprawdza.
alter table sale_fix_lines
    add column sale_type smallint;
