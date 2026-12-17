-- Kontakt wysłany w czacie (karta osoby z „Napisz”, jak w WhatsAppie). Kto dostał kartę w rozmowie, której jest
-- członkiem, może napisać do tej osoby i zobaczyć jej profil, także bez wspólnego sklepu.
alter table chat_messages add column contact_user_id uuid references users (id) on delete set null;

create index chat_messages_contact_idx on chat_messages (contact_user_id) where contact_user_id is not null;
