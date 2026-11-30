package com.intermanage.backend.mea.dto;

import java.util.List;

/**
 * Wynik szukania artykułu w formularzach MEA (wyszukiwarka listy MEA): numery MEA z pasującymi pozycjami.
 * {@code truncated}: pozycji było więcej niż limit, więc lista MEA może być niepełna (trzeba zawęzić wyszukiwanie).
 */
public record MeaArticleSearch(List<Hit> hits, boolean truncated) {

    /** MEA z pasującymi pozycjami: kilka pierwszych do pokazania i liczba wszystkich. */
    public record Hit(String number, List<Article> articles, int count) {
    }

    public record Article(String itm8, String ean, String name, String brand) {
    }
}
