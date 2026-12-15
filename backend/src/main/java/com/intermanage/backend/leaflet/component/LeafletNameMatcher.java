package com.intermanage.backend.leaflet.component;

import java.util.List;

import com.intermanage.backend.ai.component.GeminiJsonClient;

/**
 * Porównanie nazwy z gazetki z nazwą artykułu z kartoteki: czy to ten sam towar. Wyniki w kolejności par
 * ({@code null} = model pominął parę); model niedostępny = {@link GeminiJsonClient.Unavailable}.
 */
public interface LeafletNameMatcher {

    boolean available();

    List<Verdict> compare(List<Pair> pairs);

    /** Tekst z gazetki (marka i produkt) i tekst z kartoteki (marka i nazwa z Mercalys). */
    record Pair(String leaflet, String catalog) {
    }

    /** {@code reason}: krótko po polsku, czym się różnią (przy zgodnych może być puste). */
    record Verdict(boolean matches, String reason) {
    }
}
