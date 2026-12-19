package com.intermanage.backend.plucard.dto;

/**
 * Kod PLU artykułu na teraz: {@code pluCode} z raportu kartoteki albo, gdy założyło go makro po tym raporcie, z wyniku
 * makra; {@code scaleEan}: kod 24 artykułu (do cenówek). {@code state}: {@code DONE} (jest PLU), {@code NONE} (raport
 * mówi, że nie ma), {@code UNKNOWN} (raport bez kolumny PLU), a przy zleceniu z asystenta jego stan jak w
 * {@link PluCodeResponse} ({@code LINKING}, {@code WAITING}, {@code RUNNING}, {@code FAILED} z powodem w
 * {@code failure}).
 */
public record ArticlePlu(String pluCode, String scaleEan, String state, String failure) {
}
