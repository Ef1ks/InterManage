package com.intermanage.backend.common.component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/**
 * UUID v7 (RFC 9562): 48 bitów milisekund, potem losowe bity. Id nadane w chwili zdarzenia sortuje się po czasie, więc
 * wpis zapisany później (bufor, odtworzenie z pliku) staje na liście w swoim miejscu.
 */
public final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UuidV7() {
    }

    public static UUID at(Instant at) {
        long millis = at.toEpochMilli();
        long high = (millis << 16) | 0x7000L | (RANDOM.nextInt() & 0x0FFFL);
        long low = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(high, low);
    }
}
