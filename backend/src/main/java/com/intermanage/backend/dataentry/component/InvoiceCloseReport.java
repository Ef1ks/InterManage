package com.intermanage.backend.dataentry.component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Wynik makra zamknięcia faktur (tekst z RetiloDo: „Nr BL -> Nr Zamów”, „Zamknięte”, „Już zamknięte wcześniej”). Makro
 * kończy się bez błędu także wtedy, gdy części faktur nie znalazło na liście albo stanęło przed zamykaniem, więc samo
 * zakończenie nie znaczy, że każda faktura jest zamknięta.
 */
public final class InvoiceCloseReport {

    private static final String LIST = "Bony z listy:";
    private static final String ARROW = " -> ";
    private static final String CLOSED = "Zamknięte:";
    private static final String CLOSED_BEFORE = "Już zamknięte wcześniej";

    private InvoiceCloseReport() {
    }

    /** Czy makro zamknęło fakturę (teraz albo w poprzednim przebiegu); wynik bez listy bonów niczego nie rozstrzyga. */
    public static boolean closed(String message, String number) {
        if (message == null || !message.contains(LIST)) {
            return true;
        }
        Map<String, String> orders = new HashMap<>();
        Set<String> closed = new HashSet<>();
        boolean section = false;
        for (String line : message.lines().map(String::strip).toList()) {
            if (line.equals(InvoiceCloseMacro.INTEGRATION_REPORT + ":")) {
                break; // dalej jest treść strony Mercalys, a nie wynik makra
            }
            int arrow = line.lastIndexOf(ARROW);
            if (line.startsWith(CLOSED) || line.startsWith(CLOSED_BEFORE)) {
                section = true;
            } else if (arrow > 0) {
                orders.put(line.substring(0, arrow).strip(), line.substring(arrow + ARROW.length()).strip());
            } else if (!line.isEmpty() && !Character.isDigit(line.charAt(0))) {
                section = false;
            } else if (section && !line.isEmpty()) {
                closed.add(line.split(" ", 2)[0]);
            }
        }
        String order = orders.get(number.strip());
        return order != null && closed.contains(order);
    }
}
