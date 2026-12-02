package com.intermanage.backend.chat.service;

import java.io.IOException;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatSoundFile;
import com.intermanage.backend.chat.entity.ChatUserSettings;
import com.intermanage.backend.chat.repository.ChatSoundFileRepository;
import com.intermanage.backend.chat.repository.ChatUserSettingsRepository;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Własny dźwięk nowej wiadomości konta: wgranie go wybiera, usunięcie wraca do domyślnego dźwięku, a „Przywróć”
 * przywraca poprzedni plik. Widzi go tylko właściciel konta.
 */
@Service
public class ChatSoundService {

    /** Krótki sygnał: 1 MB to kilkanaście sekund MP3, a przeglądarka i tak ucina go po kilku. */
    public static final long MAX_BYTES = 1024L * 1024;
    private static final int MAX_NAME = 80;

    private final ChatSoundFileRepository sounds;
    private final ChatUserSettingsRepository chatSettings;
    private final ChatService chat;

    public ChatSoundService(ChatSoundFileRepository sounds, ChatUserSettingsRepository chatSettings, ChatService chat) {
        this.sounds = sounds;
        this.chatSettings = chatSettings;
        this.chat = chat;
    }

    @Transactional
    public ChatDtos.SoundChange upload(UUID userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("Wybierz plik dźwiękowy");
        }
        if (file.getSize() > MAX_BYTES) {
            throw ApiException.badRequest("Dźwięk może mieć najwyżej 1 MB");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać pliku");
        }
        String type = audioType(content);
        if (type == null) {
            throw ApiException.badRequest("Dźwięk to plik MP3, WAV, OGG albo M4A");
        }
        UUID previous = sounds.findActiveOf(userId).map(sound -> {
            sound.markDeleted();
            return sound.getId();
        }).orElse(null);
        sounds.flush();
        sounds.save(new ChatSoundFile(userId, name(file.getOriginalFilename()), type, content));
        own(userId).useTone(ChatUserSettings.Tone.CUSTOM);
        return new ChatDtos.SoundChange(chat.settings(userId), previous);
    }

    @Transactional
    public ChatDtos.SoundChange remove(UUID userId) {
        ChatSoundFile sound = sounds.findActiveOf(userId)
                .orElseThrow(() -> ApiException.notFound("Nie masz własnego dźwięku"));
        sound.markDeleted();
        ChatUserSettings settings = own(userId);
        if (settings.getTone() == ChatUserSettings.Tone.CUSTOM) {
            settings.useTone(ChatUserSettings.Tone.CHIME);
        }
        return new ChatDtos.SoundChange(chat.settings(userId), sound.getId());
    }

    /** „Przywróć”: wcześniejszy plik wraca i znowu gra, a obecny (jeśli jest) dostaje znacznik. */
    @Transactional
    public ChatDtos.Settings restore(UUID userId, UUID soundId) {
        ChatSoundFile sound = sounds.findOf(userId, soundId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego dźwięku"));
        if (sound.getDeletedAt() != null) {
            sounds.findActiveOf(userId).ifPresent(ChatSoundFile::markDeleted);
            sounds.flush();
            sound.restore();
            own(userId).useTone(ChatUserSettings.Tone.CUSTOM);
        }
        return chat.settings(userId);
    }

    @Transactional(readOnly = true)
    public ChatService.StoredFile file(UUID userId, UUID soundId) {
        ChatSoundFile sound = sounds.findOf(userId, soundId).filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego dźwięku"));
        return new ChatService.StoredFile(sound.getName(), sound.getContentType(), sound.getContent());
    }

    private ChatUserSettings own(UUID userId) {
        return chatSettings.findById(userId).orElseGet(() -> chatSettings.save(new ChatUserSettings(userId)));
    }

    /** Typ z pierwszych bajtów, nie z nazwy; {@code null} = nie dźwięk, który zagra każda przeglądarka. */
    static String audioType(byte[] content) {
        if (has(content, 0, "ID3") || content.length > 1 && (content[0] & 0xFF) == 0xFF
                && (content[1] & 0xE0) == 0xE0) {
            return "audio/mpeg";
        }
        if (has(content, 0, "RIFF") && has(content, 8, "WAVE")) {
            return "audio/wav";
        }
        if (has(content, 0, "OggS")) {
            return "audio/ogg";
        }
        if (has(content, 4, "ftyp")) {
            return "audio/mp4";
        }
        return null;
    }

    private static boolean has(byte[] content, int offset, String text) {
        if (content.length < offset + text.length()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (content[offset + i] != (byte) text.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** Nazwa do ustawień: nazwa pliku bez folderu i rozszerzenia. */
    static String name(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        name = name.strip();
        if (name.isEmpty()) {
            name = "Mój dźwięk";
        }
        return name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name;
    }
}
