package com.intermanage.backend.transfernote.entity;

/** Rodzaj MM z aplikacji. Nazwa stałej trafia do bazy. */
public enum TransferNoteKind {
    /** Wydanie towaru do innego sklepu. */
    ISSUE,
    /** Wycofanie albo poprawa wcześniejszej MM: linie to zmiany ilości ze znakiem. */
    REVERSAL,
    /** Przyjęcie towaru z innego sklepu: zwykłe ilości, w pliku protokołu na minusie. */
    RECEIPT
}
