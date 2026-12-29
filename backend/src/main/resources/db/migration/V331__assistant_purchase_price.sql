-- Zmiana ceny zakupu na karcie artykułu z asystenta AI („zmień cenę zakupu na 18,72”): new_purchase_price netto w linii
-- zmiany cen; price jest pusty, gdy zmienia się sama cena zakupu.
alter table promotion_request_lines
    alter column price drop not null,
    add column new_purchase_price numeric(7, 2);
