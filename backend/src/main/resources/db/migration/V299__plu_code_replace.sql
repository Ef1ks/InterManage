-- „Usuń PLU i załóż od nowa” z asystenta: makro odczytuje Kartę PLU, usuwa kod PLU z kodu 24 i zakłada nowy (np. ciasto
-- założone w złej sekcji wagi).
alter table plu_code_requests
    add column replace_plu boolean not null default false;
