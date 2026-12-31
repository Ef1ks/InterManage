package com.intermanage.backend.stocktake.component;

import java.util.List;

/** Opisy marek i artykułów z policzonych faktów. {@code articles} to numery J z tekstu faktów. */
public interface AnomalyModel {

    record Finding(String brand, boolean shortage, List<String> articles, String type, String what, String check) {
    }

    record Answer(List<Finding> brands, List<Finding> articles, String summary) {
    }

    boolean available();

    Answer describe(String facts);
}
