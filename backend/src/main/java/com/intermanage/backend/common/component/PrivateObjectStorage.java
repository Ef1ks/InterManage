package com.intermanage.backend.common.component;

import java.time.Duration;

/**
 * Prywatny magazyn plików (Cloudflare R2, bucket bez publicznego dostępu): zapis przez serwer, odczyt tylko przez
 * krótko ważny adres podpisany przez serwer po sprawdzeniu uprawnień. Na zdjęcia z czatu, które same wygasają
 * (reguła cyklu życia w buckecie).
 */
public interface PrivateObjectStorage {

    /** Czy serwer ma dane połączenia; bez nich pliki zostają w bazie. */
    boolean enabled();

    /** Zapisuje plik pod kluczem; błąd połączenia daje {@link ObjectStorage.ObjectStorageException}. */
    void put(String key, String contentType, byte[] content);

    /**
     * Adres do odczytu ważny co najmniej {@code minValidity}. {@code downloadName} różny od {@code null} każe
     * przeglądarce zapisać plik pod tą nazwą zamiast go pokazać.
     */
    String signedUrl(String key, Duration minValidity, String downloadName);
}
