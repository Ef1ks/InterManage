package com.intermanage.backend.chat.entity;

/** Rodzaj załącznika; nazwa stałej trafia do bazy. Zdjęcia i filmy wygasają po tygodniu, głosówki i pliki zostają. */
public enum ChatAttachmentKind {
    FILE,
    IMAGE,
    VIDEO,
    /** Wiadomość głosowa nagrana w czacie (plik muzyczny dołączony ręcznie to zwykły plik). */
    AUDIO
}
