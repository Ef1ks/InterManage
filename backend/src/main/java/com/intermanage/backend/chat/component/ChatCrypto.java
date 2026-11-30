package com.intermanage.backend.chat.component;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.SecretCipher;

/**
 * Szyfrowanie czatu w bazie kluczem aplikacji ({@code APP_SECRET_KEY}, AES-256-GCM przez {@link SecretCipher}): treść
 * wiadomości i pliki zapisane w bazie. Zrzut albo kopia bazy nie pokazuje wtedy rozmów. To nie jest szyfrowanie
 * end-to-end: serwer ma klucz, więc moderacja, powiadomienia i historia działają jak dotąd.
 *
 * <p>Zaszyfrowana treść zaczyna się od {@link #TEXT_PREFIX}, plik od {@link #FILE_MAGIC}; bez znacznika to dane
 * sprzed szyfrowania (albo z serwera bez klucza) i czyta się je jak są. Stare wiersze szyfruje w tle
 * {@link ChatEncryptionJob}.
 */
@Component
public class ChatCrypto {

    public static final String TEXT_PREFIX = "enc1:";
    public static final byte[] FILE_MAGIC = "IMENC1".getBytes(StandardCharsets.US_ASCII);
    public static final String UNREADABLE = "[Nie da się odczytać wiadomości]";

    private static final Logger log = LoggerFactory.getLogger(ChatCrypto.class);

    private final SecretCipher cipher;

    public ChatCrypto(SecretCipher cipher) {
        this.cipher = cipher;
    }

    public boolean enabled() {
        return cipher.available();
    }

    /** Treść do zapisu w bazie: zaszyfrowana, a bez klucza jawna. */
    public String sealText(String plain) {
        if (plain == null || !enabled()) {
            return plain;
        }
        return TEXT_PREFIX + Base64.getEncoder()
                .encodeToString(cipher.encryptBytes(plain.getBytes(StandardCharsets.UTF_8)));
    }

    /** Treść z bazy do pokazania; zaszyfrowana innym kluczem daje {@link #UNREADABLE}. */
    public String openText(String stored) {
        if (stored == null || !stored.startsWith(TEXT_PREFIX)) {
            return stored;
        }
        if (!enabled()) {
            return UNREADABLE;
        }
        try {
            byte[] data = Base64.getDecoder().decode(stored.substring(TEXT_PREFIX.length()));
            return new String(cipher.decryptBytes(data, 0), StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            log.warn("Nie da się odszyfrować wiadomości czatu (inny APP_SECRET_KEY?)");
            return UNREADABLE;
        }
    }

    public static boolean isSealed(String stored) {
        return stored != null && stored.startsWith(TEXT_PREFIX);
    }

    /** Plik do zapisu w bazie: {@link #FILE_MAGIC}, IV i szyfrogram; bez klucza jawny. */
    public byte[] sealFile(byte[] plain) {
        if (plain == null || !enabled()) {
            return plain;
        }
        byte[] encrypted = cipher.encryptBytes(plain);
        byte[] result = Arrays.copyOf(FILE_MAGIC, FILE_MAGIC.length + encrypted.length);
        System.arraycopy(encrypted, 0, result, FILE_MAGIC.length, encrypted.length);
        return result;
    }

    /** Plik z bazy; zaszyfrowany innym kluczem daje {@code null} (jak plik, którego nie ma). */
    public byte[] openFile(byte[] stored) {
        if (!isSealed(stored)) {
            return stored;
        }
        if (!enabled()) {
            return null;
        }
        try {
            return cipher.decryptBytes(stored, FILE_MAGIC.length);
        } catch (RuntimeException e) {
            log.warn("Nie da się odszyfrować pliku czatu (inny APP_SECRET_KEY?)");
            return null;
        }
    }

    public static boolean isSealed(byte[] stored) {
        if (stored == null || stored.length < FILE_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < FILE_MAGIC.length; i++) {
            if (stored[i] != FILE_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }
}
