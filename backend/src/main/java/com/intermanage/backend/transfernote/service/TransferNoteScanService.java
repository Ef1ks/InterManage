package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.deliorder.entity.DeliOrder;
import com.intermanage.backend.deliorder.entity.DeliOrderItem;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.transfernote.component.NameSimilarity;
import com.intermanage.backend.transfernote.component.OrderFormReader;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferStores;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.mapper.TransferNoteMapper;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Szkic MM ze skanu formularza: zamówienie po numerze z wydruku albo po sklepie i dniu dostawy, artykuły po kodzie spod
 * kresek albo identycznej nazwie. Czego nie da się wskazać na pewno, czeka na wybór osoby.
 */
@Service
public class TransferNoteScanService {

    /** Tyle znaków numeru zamówienia (z 36) model może pomylić, a następny kandydat musi być wyraźnie dalej. */
    private static final int NUMBER_ERRORS = 6;
    private static final int NUMBER_GAP = 4;
    private static final int NUMBER_LENGTH = 36;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999.999");
    /** Tyle razy więcej niż zamówiono wygląda na zgubiony przecinek. */
    private static final BigDecimal SUSPICIOUS = new BigDecimal("5");

    private final OrderFormReader reader;
    private final TransferNoteService service;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferArticles articles;
    private final TransferStores targets;
    private final AppUserRepository users;
    private final TransferNoteMapper mapper;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public TransferNoteScanService(OrderFormReader reader, TransferNoteService service, TransferNoteRepository notes,
            TransferNoteLineRepository lines, TransferArticles articles, TransferStores targets,
            AppUserRepository users, TransferNoteMapper mapper, JsonMapper json,
            TransactionTemplate transaction) {
        this.reader = reader;
        this.service = service;
        this.notes = notes;
        this.lines = lines;
        this.articles = articles;
        this.targets = targets;
        this.users = users;
        this.mapper = mapper;
        this.json = json;
        this.transaction = transaction;
    }

    /** Szkice z kartek: osobny na każde zamówienie (sklep). */
    public List<TransferNoteResponse> read(UUID storeId, List<OrderFormReader.Scan> scans, AppUserPrincipal principal) {
        List<OrderFormReader.Form> forms = reader.read(scans).stream().filter(form -> !form.lines().isEmpty()).toList();
        if (forms.isEmpty()) {
            throw ApiException.badRequest("Na skanie nie ma formularza zamówienia z wpisanymi ilościami");
        }
        List<UUID> ids = transaction.execute(status -> {
            boolean seesOrders = TransferNoteService.seesOrders(principal);
            List<DeliOrder> incoming = seesOrders ? service.incomingOrders(storeId) : List.of();
            record Group(DeliOrder order, OrderFormReader.Form first, List<OrderFormReader.Line> lines) {
            }
            Map<String, Group> groups = new LinkedHashMap<>();
            for (OrderFormReader.Form form : forms) {
                DeliOrder order = order(form, incoming);
                String key = order != null ? order.getId().toString()
                        : form.store() + "|" + form.deliveryDate() + "|" + form.orderNumber();
                groups.computeIfAbsent(key, missing -> new Group(order, form, new ArrayList<>())).lines()
                        .addAll(form.lines());
            }
            List<Product> formProducts = articles.form(storeId);
            return groups.values().stream()
                    .map(group -> draft(storeId, group.order(), group.first(), group.lines(), formProducts, principal))
                    .toList();
        });
        return service.all(storeId, ids);
    }

    private UUID draft(UUID storeId, DeliOrder order, OrderFormReader.Form form, List<OrderFormReader.Line> read,
            List<Product> formProducts, AppUserPrincipal principal) {
        TransferNote note = new TransferNote(storeId, users.getReferenceById(principal.getId()));
        if (order != null) {
            note.order(order.getId(), order.getDeliveryDate());
            note.target(order.getStore().getId(), TransferNoteService.label(order.getStore()));
        } else {
            note.order(null, form.deliveryDate());
            Store target = partner(storeId, form.store());
            note.target(target == null ? null : target.getId(),
                    target == null ? form.store() : TransferNoteService.label(target));
        }
        UUID id = notes.saveAndFlush(note).getId();

        List<DeliOrderItem> free = new ArrayList<>(order == null ? List.of() : order.getItems());
        record Matched(TransferNoteLine line, Product product) {
        }
        List<Matched> matched = new ArrayList<>();
        List<Product> known = new ArrayList<>(free.stream().map(DeliOrderItem::getProduct).toList());
        known.addAll(formProducts);
        for (OrderFormReader.Line one : read) {
            if (!one.handwritten() && one.delivered() == null && one.ordered() == null) {
                continue;
            }
            Product product = certain(storeId, one, known);
            DeliOrderItem item = product == null ? null : free.stream()
                    .filter(candidate -> candidate.getProduct().getId().equals(product.getId())).findFirst()
                    .orElse(null);
            free.remove(item);
            BigDecimal quantity = one.delivered() == null ? null
                    : one.delivered().min(MAX_QUANTITY).setScale(3, RoundingMode.HALF_UP);
            BigDecimal ordered = item != null ? item.getOrderedQuantity()
                    : one.ordered() == null ? null : one.ordered().min(MAX_QUANTITY).setScale(3, RoundingMode.HALF_UP);
            boolean repeated = product != null && item == null
                    && matched.stream().anyMatch(other -> other.product() != null
                            && other.product().getId().equals(product.getId()));
            TransferNoteLine line = new TransferNoteLine(id, matched.size() + 1,
                    one.handwritten() ? TransferLineSource.HANDWRITTEN : TransferLineSource.FORM, ordered, quantity,
                    one.name() != null ? one.name() : one.ean(), doubt(one, quantity, ordered, repeated));
            if (item != null) {
                line.orderItem(item.getId(), item.getOrderedQuantity());
            }
            if (product == null) {
                line.candidates(json.writeValueAsString(articles.similar(storeId, one.name(), known).stream()
                        .map(mapper::toCandidate).toList()));
            }
            matched.add(new Matched(line, product));
        }
        Map<String, TransferArticles.Article> priced = articles.withPrices(storeId,
                matched.stream().map(Matched::product).filter(Objects::nonNull).toList());
        for (Matched one : matched) {
            if (one.product() != null) {
                service.set(one.line(), priced.get(one.product().getItm8()));
            }
            lines.save(one.line());
        }
        lines.flush();
        return id;
    }

    /** Artykuł wskazany na pewno: kod spod kresek albo te same słowa w nazwie; inaczej {@code null}. */
    private Product certain(UUID storeId, OrderFormReader.Line line, List<Product> known) {
        String code = TransferArticles.key(line.ean());
        if (!code.isEmpty()) {
            Product byCode = known.stream()
                    .filter(product -> TransferArticles.key(product.getEan()).equals(code)).findFirst().orElse(null);
            if (byCode == null && code.length() >= 8) {
                try {
                    byCode = articles.byCode(storeId, code).product();
                } catch (ApiException e) {
                    // Kod źle odczytany albo spoza kartoteki: zostaje nazwa.
                    byCode = null;
                }
            }
            // Pomylona cyfra potrafi trafić w kod innego towaru, więc nazwa musi choć trochę pasować.
            if (byCode != null && (line.name() == null || NameSimilarity.score(line.name(), byCode.getName()) >= 0.4)) {
                return byCode;
            }
        }
        List<Product> same = known.stream().filter(product -> !TransferArticles.key(product.getEan()).isEmpty()
                && NameSimilarity.same(line.name(), product.getName())).distinct().toList();
        return same.stream().map(Product::getId).distinct().count() == 1 ? same.getFirst() : null;
    }

    private static String doubt(OrderFormReader.Line line, BigDecimal quantity, BigDecimal ordered,
            boolean repeated) {
        List<String> notes = new ArrayList<>();
        if (line.unsure()) {
            notes.add(line.note() == null ? "Nieczytelny wpis, sprawdź z kartką" : line.note());
        }
        if (repeated) {
            notes.add("Ten towar jest już na liście: sprawdź, czy nie policzono go dwa razy");
        }
        if (quantity != null && ordered != null && ordered.signum() > 0
                && quantity.compareTo(ordered.multiply(SUSPICIOUS)) > 0) {
            notes.add("Dużo więcej niż zamówiono");
        }
        if (line.handwritten() && quantity == null) {
            notes.add("Dopisane bez ilości");
        }
        return notes.isEmpty() ? null : String.join(". ", notes);
    }

    // --- zamówienie ---

    static DeliOrder order(OrderFormReader.Form form, List<DeliOrder> incoming) {
        String number = form.orderNumber() == null ? ""
                : form.orderNumber().toLowerCase(Locale.ROOT).replaceAll("[^0-9a-f-]", "");
        if (number.length() >= NUMBER_LENGTH - NUMBER_ERRORS) {
            record Near(DeliOrder order, int distance) {
            }
            List<Near> near = incoming.stream()
                    .map(order -> new Near(order, NameSimilarity.distance(number, order.getId().toString())))
                    .sorted(Comparator.comparingInt(Near::distance)).limit(2).toList();
            if (!near.isEmpty() && near.getFirst().distance() <= NUMBER_ERRORS && (near.getFirst().distance() == 0
                    || near.size() == 1 || near.get(1).distance() - near.getFirst().distance() >= NUMBER_GAP)) {
                return near.getFirst().order();
            }
        }
        if (form.deliveryDate() == null) {
            return null;
        }
        List<DeliOrder> sameDay = incoming.stream()
                .filter(order -> form.deliveryDate().equals(order.getDeliveryDate())
                        && matches(form.store(), order.getStore()))
                .toList();
        List<DeliOrder> open = sameDay.stream().filter(order -> order.getStatus().isOpen()).toList();
        List<DeliOrder> chosen = open.isEmpty() ? sameDay : open;
        return chosen.size() == 1 ? chosen.getFirst() : null;
    }

    private static boolean matches(String read, Store store) {
        if (read == null) {
            return false;
        }
        for (String digits : read.split("\\D+")) {
            if (digits.length() >= 3) {
                return store.hasNumber(digits);
            }
        }
        return NameSimilarity.same(read, store.getName());
    }

    private Store partner(UUID storeId, String read) {
        Collection<Store> found = targets.allowed(storeId).stream()
                .filter(store -> matches(read, store)).toList();
        return found.size() == 1 ? found.iterator().next() : null;
    }
}
