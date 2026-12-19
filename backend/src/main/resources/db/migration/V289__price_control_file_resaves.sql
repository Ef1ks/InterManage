-- Zmiana cen, której program sklepu nie przetworzył mimo udanego makra (makro trafiło w historii w wiersz innego pliku z
-- tej samej minuty): macro_resaves = ile razy serwer zapisał ją po tym ponownie, macro_failed_at = kolejne makro też jej
-- nie wprowadziło i czeka na człowieka.
alter table data_entry_price_control_files
    add column macro_resaves   integer not null default 0,
    add column macro_failed_at timestamptz;
