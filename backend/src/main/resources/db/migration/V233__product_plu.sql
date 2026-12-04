-- Kolumna PLU z codziennego raportu kartoteki („Baza danych”). Zwykle liczba całkowita, ale zapisujemy tekst, żeby
-- nietypowa wartość nie blokowała całego importu. Raport bez kolumny PLU nie zmienia zapisanych wartości.
alter table products add column plu varchar(40);
