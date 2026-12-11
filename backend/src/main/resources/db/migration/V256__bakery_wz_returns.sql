-- Weryfikacja piekarni: zwrot dopisany długopisem na WZ (ile danego artykułu wraca do dostawcy). Podsumowanie porównuje
-- go z korektą od dostawcy, a zakup z WZ z bonem bez korekt. scanned_return_quantity = zwrot odczytany ze skanu, żeby
-- widzieć i mierzyć, co poprawił pracownik (jak scanned_quantity).
alter table bakery_wz_lines
    add column return_quantity         numeric(12, 3),
    add column scanned_return_quantity numeric(12, 3);
