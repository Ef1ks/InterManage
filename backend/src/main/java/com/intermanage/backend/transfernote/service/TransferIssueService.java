package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.deliorder.repository.DeliOrderRepository;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/**
 * MM utworzona od razu, bez rozmowy z asystentem: z Wprowadzania danych, Danych z kolektorów, zamówienia garmażu i z
 * samego kolektora. Zawsze dla wskazanego sklepu i z tym samym zestawem plików.
 */
@Service
public class TransferIssueService {

    private static final Logger log = LoggerFactory.getLogger(TransferIssueService.class);
    private static final int SCALE = 3;
    private static final int LISTED_CODES = 5;

    /** Towar do MM: kod z listy i nazwa, gdyby kodu nie było w kartotece. */
    public record Wanted(String code, String name, BigDecimal quantity) {
    }

    /** MM z kolektora; {@code waiting}: dlaczego czeka w panelu na dokończenie albo {@code null}, gdy jest gotowa. */
    public record DeviceIssue(TransferNoteResponse note, String waiting) {
    }

    private final TransferNoteService service;
    private final TransferArticles articles;
    private final ProductCodeRepository codes;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final DeliOrderRepository orders;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public TransferIssueService(TransferNoteService service, TransferArticles articles, ProductCodeRepository codes,
            TransferNoteRepository notes, TransferNoteLineRepository lines, DeliOrderRepository orders,
            StoreRepository stores, AppUserRepository users, LiveEvents live, TransactionTemplate transaction) {
        this.service = service;
        this.articles = articles;
        this.codes = codes;
        this.notes = notes;
        this.lines = lines;
        this.orders = orders;
        this.stores = stores;
        this.users = users;
        this.live = live;
        this.transaction = transaction;
    }

    /** Gotowa MM. Gdy czegoś brakuje (nieznany kod, sklep z innym NIP-em), nie powstaje nic. */
    public TransferNoteResponse issue(UUID storeId, TransferNoteRequests.Issue request, AppUserPrincipal principal) {
        if ((request.storeId() == null) == (request.orderId() == null)) {
            throw ApiException.badRequest("Wybierz sklep, dla którego jest MM");
        }
        if (request.orderId() != null) {
            requireOrder(request, principal);
        }
        List<Wanted> wanted = request.lines().stream()
                .map(line -> new Wanted(line.code(), null, line.quantity())).toList();
        UUID id = transaction.execute(status -> {
            TransferNote note = new TransferNote(storeId, users.getReferenceById(principal.getId()));
            List<TransferNoteLine> found = lines(storeId, wanted);
            List<String> unknown = found.stream().filter(line -> line.getItm8() == null)
                    .map(TransferNoteLine::getReadName).toList();
            if (!unknown.isEmpty()) {
                throw ApiException.badRequest("Tych kodów nie ma w kartotece: " + unknown.stream().limit(LISTED_CODES)
                        .collect(Collectors.joining(", ")) + (unknown.size() > LISTED_CODES ? " i "
                                + (unknown.size() - LISTED_CODES) + " innych" : ""));
            }
            return save(note, found);
        });
        try {
            service.target(storeId, id, new TransferNoteRequests.ChangeTarget(request.orderId(), request.storeId()),
                    principal);
            return service.approve(storeId, id, new TransferNoteRequests.Approve(request.copies(), request.documentId(),
                    request.separate()), TransferNoteService.Actor.of(principal), orderQuantities(request));
        } catch (RuntimeException e) {
            discard(storeId, id, principal.getId());
            throw e;
        }
    }

    private static Map<UUID, BigDecimal> orderQuantities(TransferNoteRequests.Issue request) {
        if (request.orderId() == null || request.orderItems() == null || request.orderItems().isEmpty()) {
            return null;
        }
        Map<UUID, BigDecimal> result = new LinkedHashMap<>();
        request.orderItems().forEach(item -> result.put(item.id(), item.quantity()));
        return result;
    }

    /** Zamówienie z kilkoma działami może mieć kilka MM, ale drugą trzeba potwierdzić. */
    private void requireOrder(TransferNoteRequests.Issue request, AppUserPrincipal principal) {
        if (!TransferNoteService.seesOrders(principal)) {
            throw ApiException.forbidden("Brak dostępu do zamówień garmażu");
        }
        if (!orders.existsById(request.orderId())) {
            throw ApiException.notFound("Nie znaleziono zamówienia");
        }
        List<TransferNote> earlier = notes.findApprovedForOrder(request.orderId());
        if (!earlier.isEmpty() && !Boolean.TRUE.equals(request.again())) {
            throw ApiException.conflict("Do tego zamówienia jest już "
                    + TransferLedger.named(TransferLedger.number(earlier.getLast())));
        }
    }

    private void discard(UUID storeId, UUID id, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> {
                TransferNote note = service.load(storeId, id);
                if (note.getApprovedAt() == null) {
                    note.cancel(users.getReferenceById(userId));
                }
            });
        } catch (RuntimeException e) {
            log.warn("Niedokończona MM {}", id, e);
        }
    }

    private UUID save(TransferNote note, List<TransferNoteLine> found) {
        UUID id = notes.saveAndFlush(note).getId();
        found.forEach(line -> line.note(id));
        lines.saveAllAndFlush(found);
        return id;
    }

    /** Jedna linia na artykuł; nieznany kod zostaje linią bez artykułu. */
    private List<TransferNoteLine> lines(UUID storeId, List<Wanted> wanted) {
        Map<String, BigDecimal> quantities = new LinkedHashMap<>();
        Map<String, TransferArticles.Article> known = new LinkedHashMap<>();
        Map<String, String> unknown = new LinkedHashMap<>();
        for (Wanted one : wanted) {
            TransferArticles.Article article = article(storeId, one.code());
            String key = article == null ? "?" + one.code() : article.product().getItm8();
            if (article == null) {
                unknown.put(key, one.name() == null || one.name().isBlank() ? one.code()
                        : one.name() + " (" + one.code() + ")");
            } else {
                known.put(key, article);
            }
            quantities.merge(key, article == null ? one.quantity() : inMainUnit(storeId, article, one),
                    BigDecimal::add);
        }
        List<TransferNoteLine> result = new ArrayList<>();
        quantities.forEach((key, quantity) -> {
            if (quantity.signum() == 0) {
                return;
            }
            if (quantity.signum() < 0) {
                throw ApiException.badRequest("MM to wydanie towaru, więc ilość nie może być ujemna: "
                        + (known.containsKey(key) ? known.get(key).product().getName() : unknown.get(key)));
            }
            TransferNoteLine line = new TransferNoteLine(null, result.size() + 1, TransferLineSource.ADDED, null,
                    quantity, unknown.get(key), null);
            if (known.containsKey(key)) {
                service.set(line, known.get(key));
            }
            result.add(line);
        });
        if (result.isEmpty()) {
            throw ApiException.badRequest("MM nie ma pozycji z ilością");
        }
        return result;
    }

    private TransferArticles.Article article(UUID storeId, String code) {
        try {
            TransferArticles.Article found = articles.byCode(storeId, code);
            return TransferArticles.key(found.product().getEan()).isEmpty() ? null : found;
        } catch (ApiException e) {
            return null;
        }
    }

    /** Na MM idzie główny kod artykułu, więc ilość innego kodu przeliczamy: puszka z czteropaka to 0,25. */
    private BigDecimal inMainUnit(UUID storeId, TransferArticles.Article article, Wanted one) {
        String code = TransferArticles.key(one.code());
        if (code.equals(TransferArticles.key(article.product().getEan()))
                || code.equals(TransferArticles.key(article.product().getItm8()))) {
            return one.quantity();
        }
        return codes.findCurrentByItm8s(storeId, List.of(article.product().getItm8())).stream()
                .filter(found -> TransferArticles.key(found.getEan()).equals(code)).map(ProductCode::getSalePack)
                .filter(pack -> pack != null && pack.signum() > 0).findFirst()
                .map(pack -> one.quantity().multiply(pack).setScale(SCALE, RoundingMode.HALF_UP))
                .orElse(one.quantity());
    }

    // --- kolektor ---

    /**
     * MM wysłana z kolektora. Bez sklepu, z nieznanym towarem albo przy błędzie czeka w panelu na dokończenie, bo listy z
     * kolektora nie da się wysłać drugi raz.
     */
    public DeviceIssue fromDevice(UUID storeId, String device, String targetNumber, List<Wanted> wanted, int copies) {
        UUID id = transaction.execute(status -> save(TransferNote.fromDevice(storeId, device), lines(storeId, wanted)));
        String waiting = null;
        try {
            Store target = targetNumber == null || targetNumber.isBlank() ? null : stores.findActiveOrdered().stream()
                    .filter(store -> store.hasNumber(targetNumber.strip())).findFirst().orElse(null);
            if (target != null) {
                service.target(storeId, id, new TransferNoteRequests.ChangeTarget(null, target.getId()), null);
            }
            long unknown = service.get(storeId, id).lines().stream().filter(line -> line.itm8() == null).count();
            if (target == null) {
                waiting = "wybierz sklep w panelu MM między sklepami";
            } else if (unknown > 0) {
                waiting = "nieznany towar (" + unknown + "), dokończ w panelu MM między sklepami";
            } else {
                service.approve(storeId, id, new TransferNoteRequests.Approve(copies),
                        TransferNoteService.Actor.collector());
            }
        } catch (ApiException e) {
            waiting = e.getMessage();
        }
        if (waiting != null) {
            live.publish(storeId, TransferNoteService.TOPIC, Map.of());
        }
        return new DeviceIssue(service.get(storeId, id), waiting);
    }
}
