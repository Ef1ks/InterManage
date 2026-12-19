-- Przeniesienie kodu z innego artykułu i dopięcie do artykułu, którego nie ma jeszcze w raporcie kartoteki.
-- moved_from_itm8: artykuł, z którego makro najpierw usuwa kod; puste = kod był wolny.
alter table product_code_links add column moved_from_itm8 varchar(13);
-- article_ean: EAN artykułu założonego po ostatnim raporcie (ITM8 jeszcze nie znamy, itm8 ma wtedy ten sam EAN).
alter table product_code_links add column article_ean varchar(13);
