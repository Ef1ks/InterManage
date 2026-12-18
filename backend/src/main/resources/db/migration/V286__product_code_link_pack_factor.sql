-- Dopięcie kodu z opakowaniem i współczynnikiem ceny (pola „Opak. sprzedaż” i „Współcz. ceny” na Karcie EAN).
-- sale_pack: opakowanie kodu, z którego kod powstaje (4-pak 1, puszka z czteropaka 0,25); puste = makro go nie zmienia.
-- price_factor: współczynnik ceny kodu promocyjnego (kod 30… = obniżka o 30% = 0,7); puste = makro go nie zmienia (1).
alter table product_code_links add column sale_pack numeric(12, 3);
alter table product_code_links add column price_factor numeric(10, 3);
