package com.intermanage.backend.assistant.component;

import java.util.List;

/** Odczyt zdjęć produktów wysłanych do asystenta: co to za towar i jakie ma kody. Testy podstawiają własny odczyt. */
public interface AssistantPhotoReader {

    record Photo(byte[] content, String contentType) {
    }

    /** Odczyt jednego zdjęcia; czego nie widać, jest puste. {@code barcodes}: cyfry spod kodów kreskowych. */
    record Reading(String brand, String name, String variant, String size, String other, List<String> barcodes) {
    }

    /** Odczyty w kolejności zdjęć. */
    List<Reading> read(List<Photo> photos);
}
