package com.intermanage.backend.chat.service;

import java.util.regex.Pattern;

/**
 * Formatowanie treści jak w WhatsAppie: {@code *pogrubienie*}, {@code _kursywa_}, {@code ~przekreślenie~},
 * {@code `kod`}, bloki {@code ```}. Znaczniki zostają w treści i rysuje je aplikacja (`features/chat/formatted-text`,
 * w telefonie `lib/chat-markup.ts`); w podglądach i powiadomieniach pokazujemy sam tekst. Zasada znacznika jest wszędzie ta sama: otwiera go
 * znak na początku słowa, zamyka znak na końcu słowa, w jednej linii (więc 3*4 i nazwa_pliku zostają).
 */
final class ChatFormat {

    private static final Pattern BLOCK = Pattern.compile("```\\s?([\\s\\S]+?)\\s?```");
    private static final Pattern CODE = Pattern.compile("`([^`\\n]+)`");
    private static final Pattern MARK = Pattern.compile(
            "(?<![\\p{L}\\p{N}*_~])([*_~])(?=\\S)([^\\n]*?\\S)\\1(?![\\p{L}\\p{N}*_~])");

    private ChatFormat() {
    }

    /** Treść bez znaczników formatowania. */
    static String plain(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = CODE.matcher(BLOCK.matcher(text).replaceAll("$1")).replaceAll("$1");
        // Znaczniki bywają zagnieżdżone (*_tekst_*), więc zdejmujemy je warstwami.
        for (int layer = 0; layer < 3; layer++) {
            String next = MARK.matcher(result).replaceAll("$2");
            if (next.equals(result)) {
                break;
            }
            result = next;
        }
        return result;
    }
}
