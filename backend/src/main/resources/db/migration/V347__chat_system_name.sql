-- Rozmowa ze sprawami do załatwienia nazywa się „Retilo”, jak aplikacja (do tej pory „Intermanage”, V346).
update chat_conversations set name = 'Retilo' where kind = 'SYSTEM' and name = 'Intermanage';
