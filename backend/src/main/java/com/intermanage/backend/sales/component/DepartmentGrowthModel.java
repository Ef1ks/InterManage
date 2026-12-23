package com.intermanage.backend.sales.component;

import java.util.List;

import com.intermanage.backend.sales.entity.GrowthConfidence;

/** Model AI, który wyjaśnia z faktów policzonych przez serwer, dlaczego dział odstaje od wzrostu całego sklepu. */
public interface DepartmentGrowthModel {

    boolean available();

    /**
     * Wyjaśnienia działów w kolejności {@code departments}; element {@code null} = model pominął dział. Jedno zapytanie
     * do modelu na całą listę. {@code common}: okresy i wzrost całych sklepów, wspólne dla działów.
     */
    List<Answer> explain(String common, List<String> departments);

    record Answer(String why, String otherStores, List<String> actions, String caution,
            GrowthConfidence confidence) {
    }
}
