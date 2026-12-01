-- Opis grupy i czatu sklepu w panelu informacji o rozmowie (jak w WhatsAppie); zmienia go ten, kto zmienia nazwę.
alter table chat_conversations
    add column description text,
    add constraint chat_conversations_description_check check (char_length(description) <= 500);
