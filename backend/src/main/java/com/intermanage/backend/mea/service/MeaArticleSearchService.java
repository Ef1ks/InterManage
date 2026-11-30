package com.intermanage.backend.mea.service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.mea.dto.MeaArticleSearch;
import com.intermanage.backend.mea.repository.MeaDocumentRepository;

/**
 * Szukanie MEA po artykułach: formularze MEA są w bazie (wspólne dla sieci), więc wyszukiwarka listy MEA znajduje też
 * MEA, w których jest artykuł o danej nazwie, marce, EAN-ie albo ITM8.
 */
@Service
public class MeaArticleSearchService {

    /** Najwięcej pozycji z bazy na jedno szukanie; więcej = wynik ucięty (najstarsze MEA odpadają). */
    static final int LINE_LIMIT = 3000;
    /** Tyle pasujących artykułów pokazujemy przy MEA. */
    static final int SHOWN_ARTICLES = 3;
    /** Najkrótsze szukanie (cały tekst bez spacji), żeby jedna litera nie przeglądała wszystkiego. */
    static final int MIN_LENGTH = 3;

    private final MeaDocumentRepository documents;

    public MeaArticleSearchService(MeaDocumentRepository documents) {
        this.documents = documents;
    }

    @Transactional(readOnly = true)
    public MeaArticleSearch search(String query) {
        String[] words = words(query);
        if (String.join("", words).length() < MIN_LENGTH) {
            return new MeaArticleSearch(List.of(), false);
        }
        List<MeaDocumentRepository.SearchLine> lines = documents.searchLines(words, LINE_LIMIT + 1);
        boolean truncated = lines.size() > LINE_LIMIT;
        Map<String, List<MeaDocumentRepository.SearchLine>> byNumber = new LinkedHashMap<>();
        for (MeaDocumentRepository.SearchLine line : truncated ? lines.subList(0, LINE_LIMIT) : lines) {
            byNumber.computeIfAbsent(line.getNumber(), number -> new ArrayList<>()).add(line);
        }
        List<MeaArticleSearch.Hit> hits = new ArrayList<>();
        byNumber.forEach((number, found) -> hits.add(new MeaArticleSearch.Hit(number,
                found.stream().limit(SHOWN_ARTICLES)
                        .map(line -> new MeaArticleSearch.Article(line.getMeaItm8(), line.getEan(), line.getName(),
                                line.getBrand()))
                        .toList(),
                found.size())));
        return new MeaArticleSearch(hits, truncated);
    }

    /** Słowa jak w bazie: małe litery bez polskich znaków, bez znaków LIKE. */
    static String[] words(String query) {
        if (query == null) {
            return new String[0];
        }
        String plain = Normalizer.normalize(query.toLowerCase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[%_\\\\]", " ");
        return Arrays.stream(plain.trim().split("\\s+")).filter(word -> !word.isEmpty()).toArray(String[]::new);
    }
}
