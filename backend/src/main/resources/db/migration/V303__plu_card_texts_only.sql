-- Zmiana samej Karty PLU z asystenta AI („zmień skład / producenta / przechowywanie / termin”): artykuł ma już kod
-- PLU, makro wpisuje tylko podane teksty i termin, bez zmiany jednostki, typu PLU i numeru. Brak kodu PLU na kodzie 24
-- w Mercalys = błąd makra, a nie zakładanie nowego.
alter table plu_code_requests
    add column texts_only boolean not null default false;
