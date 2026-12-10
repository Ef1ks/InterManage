-- Karta PLU: termin spożycia wpisany ręcznie przy rodzaju „Inne” (pusty = termin w Mercalys bez zmian).
alter table plu_card_requests
    add column shelf_life_days integer;
