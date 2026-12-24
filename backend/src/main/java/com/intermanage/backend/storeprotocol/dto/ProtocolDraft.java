package com.intermanage.backend.storeprotocol.dto;

import java.math.BigDecimal;
import java.util.List;

import com.intermanage.backend.store.entity.ProtocolKind;

/**
 * Protokół do zatwierdzenia. {@code label}: nazwa rodzaju dla osoby; {@code value}: wartość netto według ostatniego
 * zakupu (puste = przy którejś pozycji nieznana); {@code warnings}: co wygląda na pomyłkę.
 */
public record ProtocolDraft(ProtocolKind kind, String label, List<Item> items, BigDecimal value,
        List<String> warnings) {

    /**
     * {@code stock} z ostatniego raportu kartoteki, {@code unitNet} cena netto ostatniego zakupu. Puste {@code itm8} =
     * artykuł wybiera osoba: {@code readName} to nazwa z kartki albo od osoby, {@code candidates} podobne artykuły.
     * Pusta {@code quantity} = nieczytelna, wpisuje ją osoba. {@code note}: skąd ilość.
     */
    public record Item(String itm8, String ean, String name, String brand, String unit, BigDecimal stock,
            BigDecimal unitNet, BigDecimal quantity, String readName, String note, List<Candidate> candidates) {
    }

    public record Candidate(String itm8, String ean, String name, String brand) {
    }
}
