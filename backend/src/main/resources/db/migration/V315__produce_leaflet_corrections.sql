-- Formularz IMC bywa z zapowiedzią, że cena bazowa (zakup sklepu) zostanie skorygowana, np. jabłka 2,95 -> 2,75.
-- Wcześniej odczyt nie miał na to pola i informacja przepadała. note: krótka uwaga z formularza do artykułu.
alter table produce_leaflet_lines
    add column corrected_base_price numeric(10, 2),
    add column note                 varchar(300);
