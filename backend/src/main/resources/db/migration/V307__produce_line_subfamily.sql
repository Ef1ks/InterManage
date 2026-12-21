-- Kontrola cen zakupów świeżych: podrodzina pozycji z chwili wczytania, do podziału na warzywa i mięso także dla
-- nowego artykułu, którego nie ma jeszcze w kartotece (dostawa z bazy: rejon z dokumentu).
alter table produce_lines add column subfamily_code varchar(6);
