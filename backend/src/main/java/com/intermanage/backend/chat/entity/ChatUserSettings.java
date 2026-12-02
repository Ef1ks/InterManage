package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Ustawienia czatu konta: potwierdzenia odczytu, kiedy gra dźwięk i jaki. Wiersz nadpisywany (sam wybór), bez wiersza domyślne. */
@Entity
@Table(name = "chat_user_settings")
public class ChatUserSettings {

    /** Kiedy przeglądarka gra dźwięk nowej wiadomości. */
    public enum Sound {
        NONE, MENTIONS, ALL
    }

    /** Jaki dźwięk gra przeglądarka: wbudowany (syntezowany, bez pliku) albo {@code CUSTOM} = własny plik konta. */
    public enum Tone {
        CHIME, DROP, PING, MARIMBA, BELL, KNOCK, POP, BLIP, HARP, XYLOPHONE, GLASS, RISE, DING_DONG, CHIRP, CUSTOM
    }

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "read_receipts", nullable = false)
    private boolean readReceipts = true;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Sound sound = Sound.MENTIONS;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Tone tone = Tone.CHIME;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChatUserSettings() {
    }

    public ChatUserSettings(UUID userId) {
        this.userId = userId;
        this.updatedAt = Instant.now();
    }

    /** {@code tone} puste = bez zmiany (starsza aplikacja nie zna wyboru dźwięku). */
    public void change(boolean readReceipts, Sound sound, Tone tone) {
        this.readReceipts = readReceipts;
        this.sound = sound;
        if (tone != null) {
            this.tone = tone;
        }
        this.updatedAt = Instant.now();
    }

    /** Wgranie własnego dźwięku go wybiera, usunięcie wraca do domyślnego. */
    public void useTone(Tone tone) {
        this.tone = tone;
        this.updatedAt = Instant.now();
    }

    public UUID getUserId() {
        return userId;
    }

    public boolean isReadReceipts() {
        return readReceipts;
    }

    public Sound getSound() {
        return sound;
    }

    public Tone getTone() {
        return tone;
    }
}
