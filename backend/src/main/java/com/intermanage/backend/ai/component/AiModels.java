package com.intermanage.backend.ai.component;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.entity.AiFeature;
import com.intermanage.backend.common.component.StoreTime;

/**
 * Który model Gemini obsługuje daną funkcję. Proste zadania ({@link #LIGHT}) idą na mały model, reszta na mocny:
 * do końca 2026 to 3.8 Flash, od {@link #HYDROGEN_FROM} Gemini 4 Hydrogen: wtedy kosztują tyle samo,
 * wcześniej 3.8 jest o połowę tańszy. Ustawienia serwera mają pierwszeństwo: {@code GEMINI_STRONG_MODEL},
 * {@code GEMINI_LIGHT_MODEL} i wyjątki dla pojedynczych funkcji {@code GEMINI_FEATURE_MODELS}
 * ({@code ASSISTANT=gemini-3.8-flash,MEAT_SCAN=gemini-4-hydrogen}). Mały model jest też zapasem, gdy wybrany nie
 * odpowiada ({@link GeminiJsonClient}). Nazwy i marki nowych artykułów mają Hydrogen od razu, bo w teście 2026-12-15
 * 3.8 Flash trafiał markę tak samo jak mały model.
 */
@Component
public class AiModels {

    static final String STRONG_2026 = "gemini-3.8-flash";
    static final String STRONG = "gemini-4-hydrogen";
    static final LocalDate HYDROGEN_FROM = LocalDate.of(2027, 1, 1);

    private static final Set<AiFeature> LIGHT = Set.of(AiFeature.DATA_ENTRY_SUGGESTIONS, AiFeature.DATA_ENTRY_NAMES,
            AiFeature.DELIVERY_DOCUMENT_SCAN, AiFeature.OFFER_NOMENCLATURE);

    /** Sprawdzone tylko na Hydrogen i bez małego modelu w zapasie. */
    private static final Set<AiFeature> HYDROGEN_ONLY = Set.of(AiFeature.DATA_ENTRY_BRANDS,
            AiFeature.STOCKTAKE_ANOMALIES);

    private final String strong;
    private final String light;
    private final Map<AiFeature, String> features;

    public AiModels(@Value("${app.ai.gemini.strong-model:}") String strong,
            @Value("${app.ai.gemini.light-model}") String light,
            @Value("${app.ai.gemini.feature-models:}") String features) {
        this.strong = strong.strip();
        this.light = light.strip();
        this.features = parse(features);
    }

    public String of(AiFeature feature) {
        return of(feature, LocalDate.now(StoreTime.ZONE));
    }

    String of(AiFeature feature, LocalDate day) {
        String own = features.get(feature);
        if (own != null) {
            return own;
        }
        if (HYDROGEN_ONLY.contains(feature)) {
            return STRONG;
        }
        if (LIGHT.contains(feature)) {
            return light;
        }
        return !strong.isEmpty() ? strong : day.isBefore(HYDROGEN_FROM) ? STRONG_2026 : STRONG;
    }

    /**
     * Model na czas, gdy wybrany jest przeciążony albo nie odpowiada; pusty = bez zapasu. Nazwy i marki go nie mają, bo
     * mały model podaje je już w zapytaniu o podrodzinę, ani raport anomalii, bo mały model gubi w nim marki.
     */
    public String fallback(AiFeature feature) {
        return HYDROGEN_ONLY.contains(feature) ? "" : light;
    }

    /** Literówka w ustawieniu zatrzymuje start backendu, zamiast po cichu zostawić inny model. */
    private static Map<AiFeature, String> parse(String text) {
        Map<AiFeature, String> models = new EnumMap<>(AiFeature.class);
        for (String entry : text.split(",")) {
            if (entry.isBlank()) {
                continue;
            }
            String[] pair = entry.split("=", 2);
            if (pair.length != 2 || pair[1].isBlank()) {
                throw new IllegalArgumentException("GEMINI_FEATURE_MODELS: oczekiwano FUNKCJA=model, jest: " + entry);
            }
            models.put(AiFeature.valueOf(pair[0].strip()), pair[1].strip());
        }
        return models;
    }
}
