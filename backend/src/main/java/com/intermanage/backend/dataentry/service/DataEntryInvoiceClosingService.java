package com.intermanage.backend.dataentry.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.InvoiceCloseMacro;
import com.intermanage.backend.dataentry.dto.InvoiceClosingItem;
import com.intermanage.backend.dataentry.entity.DataEntryInvoiceClosing;
import com.intermanage.backend.dataentry.entity.DataEntryXmlExport;
import com.intermanage.backend.dataentry.mapper.DataEntryInvoiceClosingMapper;
import com.intermanage.backend.dataentry.repository.DataEntryInvoiceClosingRepository;

/**
 * Kolejka faktur do zamknięcia w programie sklepu. Zapis pliku XML na dysku dodaje fakturę raz. Skrypt do schowka
 * składa przeglądarka, makro na komputer sklepu serwer ({@link InvoiceCloseMacro}), a serwer pamięta, co już poszło. Wygenerowane da się skopiować ponownie, bo schowek łatwo
 * nadpisać, a usunięcie to znacznik.
 */
@Service
public class DataEntryInvoiceClosingService {

    /** Nazwa pliku to {@code <nr sklepu>_<kod dostawcy albo NIP>_<nazwa>_<nr faktury>.xml}; NIP ma 10 cyfr, kod mniej. */
    private static final Pattern SUPPLIER_CODE = Pattern.compile("^\\d+_(\\d{1,9})_");

    private final DataEntryInvoiceClosingRepository closings;
    private final DataEntryInvoiceClosingMapper mapper;
    private final AppUserRepository users;

    public DataEntryInvoiceClosingService(DataEntryInvoiceClosingRepository closings,
            DataEntryInvoiceClosingMapper mapper, AppUserRepository users) {
        this.closings = closings;
        this.mapper = mapper;
        this.users = users;
    }

    /**
     * Plik zapisany na dysku: nowa faktura trafia do kolejki, a ta sama faktura nie daje drugiego wpisu, tylko wraca do
     * kolejki z nowym plikiem (też po zamknięciu i usunięciu z listy).
     */
    @Transactional
    public Optional<DataEntryInvoiceClosing> register(DataEntryXmlExport export, UUID userId) {
        String number = export.getDocumentNumber();
        if (number == null || number.isBlank()) {
            return Optional.empty();
        }
        String code = supplierCode(export.getFileName());
        Optional<DataEntryInvoiceClosing> existing = closings.findByStoreIdAndSupplierCodeAndDocumentNumber(
                export.getStoreId(), code, number);
        if (existing.isPresent()) {
            existing.get().refresh(export.getId(), export.getSupplierName(), export.getDocumentDate(),
                    export.getNetValue());
            return existing;
        }
        return Optional.of(closings.save(new DataEntryInvoiceClosing(export.getStoreId(), export.getId(), code,
                number, export.getSupplierName(), export.getDocumentDate(), export.getNetValue(), user(userId))));
    }

    @Transactional(readOnly = true)
    public List<InvoiceClosingItem> list(UUID storeId) {
        return closings.findByStoreIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(storeId).stream().map(mapper::toItem)
                .toList();
    }

    /** Faktury z kolejki do makra zamknięcia, w kolejności {@code ids}; usuniętych i cudzych nie ma. */
    @Transactional(readOnly = true)
    public List<InvoiceCloseMacro.Document> forMacro(UUID storeId, List<UUID> ids) {
        Map<UUID, DataEntryInvoiceClosing> found = new HashMap<>();
        closings.findByStoreIdAndIdIn(storeId, ids).stream().filter(closing -> closing.getDeletedAt() == null)
                .forEach(closing -> found.put(closing.getId(), closing));
        return ids.stream().distinct().map(found::get).filter(Objects::nonNull)
                .map(closing -> new InvoiceCloseMacro.Document(closing.getDocumentNumber(), closing.getSupplierCode()))
                .toList();
    }

    /**
     * Faktury, których nowych artykułów nikt nie potwierdził (makro „Wczytaj nowe artykuły” albo „Tak” pracownika),
     * nie zamykają się żadną drogą: program sklepu przyjąłby dokument z artykułami, których jeszcze nie ma.
     */
    @Transactional(readOnly = true)
    public void requireArticlesConfirmed(UUID storeId, List<UUID> ids) {
        List<String> pending = closings.findByStoreIdAndIdIn(storeId, ids).stream()
                .filter(DataEntryInvoiceClosing::isNewArticlesPending)
                .map(DataEntryInvoiceClosing::getDocumentNumber).toList();
        if (!pending.isEmpty()) {
            throw ApiException.conflict("Najpierw potwierdź, że nowe artykuły są w programie sklepu: "
                    + String.join(", ", pending)).withProperty("newArticlesPending", true);
        }
    }

    @Transactional
    public List<InvoiceClosingItem> markGenerated(UUID storeId, List<UUID> ids, UUID userId) {
        requireArticlesConfirmed(storeId, ids);
        return change(storeId, ids, closing -> closing.markGenerated(user(userId)));
    }

    @Transactional
    public List<InvoiceClosingItem> delete(UUID storeId, List<UUID> ids, UUID userId) {
        return change(storeId, ids, closing -> closing.delete(user(userId)));
    }

    @Transactional
    public List<InvoiceClosingItem> restore(UUID storeId, List<UUID> ids) {
        return change(storeId, ids, DataEntryInvoiceClosing::restore);
    }

    private List<InvoiceClosingItem> change(UUID storeId, List<UUID> ids, Consumer<DataEntryInvoiceClosing> action) {
        closings.findByStoreIdAndIdIn(storeId, ids).forEach(action);
        closings.flush();
        return list(storeId);
    }

    private AppUser user(UUID userId) {
        return userId != null ? users.getReferenceById(userId) : null;
    }

    static String supplierCode(String fileName) {
        Matcher matcher = SUPPLIER_CODE.matcher(fileName);
        return matcher.find() ? matcher.group(1) : "";
    }
}
