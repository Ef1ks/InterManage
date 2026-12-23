package com.intermanage.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.sales.component.SupplierTaskSheet;

/** Prawdziwa lista od właściciela (folder {@code pliki}, poza gitem); bez pliku test się nie uruchamia. */
class SupplierTaskSheetRealFileTests {

    private static final Path FILE = Path.of("../pliki/Zadanie_dostawca_2025.xlsx");

    static boolean available() {
        return Files.exists(FILE);
    }

    @Test
    @EnabledIf("available")
    void readsWholeList() throws Exception {
        SupplierTaskSheet.Sheet sheet = new SupplierTaskSheet(new XlsxReader()).parse(Files.readAllBytes(FILE));
        assertThat(sheet.skipped()).isEmpty();
        assertThat(sheet.rows()).hasSize(233);
        assertThat(sheet.rows().getFirst()).isEqualTo(new SupplierTaskSheet.Row("01", "zdrowa żywność", "D0000059",
                "(W)_Radix-Bis Sp. z o.o.", "6040164780"));
        assertThat(sheet.rows().stream().map(SupplierTaskSheet.Row::supplierNumber).distinct()).hasSize(200);
    }
}
