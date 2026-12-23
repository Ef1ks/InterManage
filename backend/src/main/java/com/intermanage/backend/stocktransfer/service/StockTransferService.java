package com.intermanage.backend.stocktransfer.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.component.StockTransferMacro;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.promotion.dto.PromotionSetupArticle;
import com.intermanage.backend.promotion.service.PromotionSetupService;
import com.intermanage.backend.stocktransfer.dto.StockTransferCreateRequest;
import com.intermanage.backend.stocktransfer.dto.StockTransferDraft;
import com.intermanage.backend.stocktransfer.dto.StockTransferResponse;
import com.intermanage.backend.stocktransfer.entity.StockTransfer;
import com.intermanage.backend.stocktransfer.entity.StockTransferLine;
import com.intermanage.backend.stocktransfer.mapper.StockTransferMapper;
import com.intermanage.backend.stocktransfer.repository.StockTransferLineRepository;
import com.intermanage.backend.stocktransfer.repository.StockTransferRepository;

/**
 * Przeniesienie stanu z jednego artykułu na drugi zlecone asystentowi AI: 1:1 albo w proporcji (1 szt. za 100 zł na
 * 20 szt. po 5 zł). Wartość FIFO przenosi Mercalys, więc każda para idzie osobnym przesunięciem
 * ({@link StockTransferMacro}).
 *
 * <p>Przeniesienia nie wolno puścić drugi raz: „Ponów” bierze tylko pary, których makro na pewno nie przeniosło, a o
 * parę, na której stanęło przy potwierdzaniu, pyta osobę ({@link #resolve}).
 */
@Service
public class StockTransferService {

    private static final Logger log = LoggerFactory.getLogger(StockTransferService.class);
    static final String TOPIC = "stock-transfers";
    private static final String CHECK_FIRST = "Najpierw sprawdź w Mercalys, czy stan jest przeniesiony";
    private static final int TITLE_LENGTH = 200;
    /** Cena jednostki po przeniesieniu tyle razy inna od ceny zakupu artykułu wygląda na pomyłkę w ilości. */
    private static final BigDecimal COST_RATIO = new BigDecimal("1.5");

    private final StockTransferRepository transfers;
    private final StockTransferLineRepository lines;
    private final PromotionSetupService articles;
    private final ProductRepository products;
    private final AgentMacroService macros;
    private final AppUserRepository users;
    private final StockTransferMapper mapper;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public StockTransferService(StockTransferRepository transfers, StockTransferLineRepository lines,
            PromotionSetupService articles, ProductRepository products, AgentMacroService macros,
            AppUserRepository users, StockTransferMapper mapper, LiveEvents live, TransactionTemplate transaction) {
        this.transfers = transfers;
        this.lines = lines;
        this.articles = articles;
        this.products = products;
        this.macros = macros;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
        this.transaction = transaction;
    }

    /**
     * Para do zatwierdzenia; nic nie zapisuje. {@code fromQuantity} puste = cały stan z kartoteki, {@code toQuantity}
     * puste = tyle samo (1:1).
     */
    public StockTransferDraft draft(UUID storeId, String from, BigDecimal fromQuantity, String to,
            BigDecimal toQuantity) {
        Article source = article(storeId, from);
        Article target = article(storeId, to);
        if (source.product().getItm8().equals(target.product().getItm8())) {
            throw ApiException.badRequest("To ten sam artykuł: " + source.product().getName());
        }
        BigDecimal stock = source.product().getStock();
        if (fromQuantity == null && (stock == null || stock.signum() <= 0)) {
            throw ApiException.conflict("Artykuł " + source.product().getName() + " nie ma w kartotece stanu na plusie. "
                    + "Podaj ilość do przeniesienia");
        }
        BigDecimal taken = quantity(source, fromQuantity == null ? stock : fromQuantity);
        BigDecimal given = quantity(target, toQuantity == null ? taken : toQuantity);
        BigDecimal value = source.price() == null ? null
                : source.price().multiply(taken).setScale(2, RoundingMode.HALF_UP);
        BigDecimal unitCost = source.price() == null ? null
                : source.price().multiply(taken).divide(given, 4, RoundingMode.HALF_UP);
        List<String> warnings = new ArrayList<>();
        if (stock != null && stock.compareTo(taken) < 0) {
            warnings.add("W kartotece stan " + source.product().getName() + " to " + plain(stock)
                    + ", więc po przeniesieniu zejdzie poniżej zera");
        }
        if (unitCost != null && target.price() != null
                && (unitCost.compareTo(target.price().multiply(COST_RATIO)) > 0
                        || unitCost.multiply(COST_RATIO).compareTo(target.price()) < 0)) {
            warnings.add("Jednostka wyjdzie po ok. " + money(unitCost) + " zł, a ostatni zakup tego artykułu to "
                    + money(target.price()) + " zł. Sprawdź ilości (przy gratisach to normalne)");
        }
        return new StockTransferDraft(source.side(taken), target.side(given), value, unitCost, warnings);
    }

    /** „Tak, przenieś”: wszystkie pary w jednym makrze. Makro, które nie ruszy, zostawia powód i „Ponów”. */
    public StockTransferResponse create(UUID storeId, StockTransferCreateRequest body, UUID userId) {
        UUID id = transaction.execute(status -> {
            lock(storeId);
            List<UUID> proposals = body.items().stream().map(StockTransferCreateRequest.Item::proposalId)
                    .filter(Objects::nonNull).toList();
            if (new HashSet<>(proposals).size() < proposals.size() || forProposals(storeId, proposals).values()
                    .stream().anyMatch(transfer -> !transfer.status().equals("CANCELLED"))) {
                throw ApiException.conflict("To przeniesienie jest już zlecone");
            }
            StockTransfer transfer = transfers.saveAndFlush(
                    new StockTransfer(storeId, Boolean.TRUE.equals(body.print()), users.getReferenceById(userId)));
            int position = 0;
            for (StockTransferCreateRequest.Item item : body.items()) {
                lines.save(new StockTransferLine(transfer.getId(), ++position, item.proposalId(),
                        draft(storeId, item.from(), item.fromQuantity(), item.to(), item.toQuantity())));
            }
            return transfer.getId();
        });
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private void send(UUID storeId, UUID id, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> start(storeId, id, userId));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, id).failed(e.getMessage()));
        } catch (RuntimeException e) {
            log.warn("Makro przeniesienia stanów {}", id, e);
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Nie udało się zlecić makra"));
        }
    }

    private void start(UUID storeId, UUID id, UUID userId) {
        lock(storeId);
        StockTransfer transfer = load(storeId, id);
        AgentMacroApi.Job previous = job(transfer);
        if (previous != null && previous.finishedAt() == null) {
            return;
        }
        if (previous != null && previous.status().equals(AgentMacroStatus.CANCELLED.name())
                && previous.startedAt() == null) {
            // To samo zlecenie wraca do kolejki: nowe obok niego mogłoby po „Przywróć” w panelu pójść drugi raz.
            transfer.sent(macros.restore(storeId, previous.id()).id());
            transfers.flush();
            return;
        }
        List<StockTransferLine> found = lines.findByTransferIdOrderByPosition(id);
        if (found.stream().anyMatch(line -> state(line, previous).equals("UNKNOWN"))) {
            throw ApiException.conflict(CHECK_FIRST);
        }
        List<StockTransferLine> waiting = new ArrayList<>();
        for (StockTransferLine line : found) {
            if (state(line, previous).equals("DONE")) {
                if (line.getDoneAt() == null) {
                    line.done();
                }
                line.inMacro(null);
            } else {
                waiting.add(line);
                line.inMacro(waiting.size());
            }
        }
        if (waiting.isEmpty()) {
            throw ApiException.conflict("Wszystkie stany są już przeniesione");
        }
        String macro = StockTransferMacro.build(waiting.stream().map(line -> List.of(
                new StockTransferMacro.Item(line.getFromEan(), line.getFromQuantity().negate()),
                new StockTransferMacro.Item(line.getToEan(), line.getToQuantity()))).toList(), transfer.isPrint());
        transfer.sent(macros.stockTransfer(storeId, title(waiting), macro, id.toString(), waiting.size(), null, userId)
                .id());
        transfers.flush();
    }

    private static String title(List<StockTransferLine> waiting) {
        if (waiting.size() > 1) {
            return "Przeniesienie stanów (" + waiting.size() + ")";
        }
        StockTransferLine line = waiting.getFirst();
        String title = "Przeniesienie stanu: " + plain(line.getFromQuantity()) + " × " + line.getFromName() + " → "
                + plain(line.getToQuantity()) + " × " + line.getToName();
        return title.length() <= TITLE_LENGTH ? title : title.substring(0, TITLE_LENGTH - 1) + "…";
    }

    /** „Ponów”: nowe makro tylko z par, które na pewno nie są przeniesione. */
    public StockTransferResponse retry(UUID storeId, UUID id, UUID userId) {
        String status = get(storeId, id).status();
        if (status.equals("CHECK")) {
            throw ApiException.conflict(CHECK_FIRST);
        }
        if (!status.equals("FAILED")) {
            throw ApiException.conflict("To zlecenie nie czeka na ponowienie");
        }
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Osoba sprawdziła w Mercalys parę, przy której makro stanęło na potwierdzeniu. */
    public StockTransferResponse resolve(UUID storeId, UUID id, UUID lineId, boolean moved) {
        transaction.executeWithoutResult(status -> {
            lock(storeId);
            StockTransfer transfer = load(storeId, id);
            StockTransferLine line = lines.findById(lineId).filter(found -> found.getTransferId().equals(id))
                    .orElseThrow(() -> ApiException.notFound("Nie ma takiego przeniesienia"));
            if (!state(line, job(transfer)).equals("UNKNOWN")) {
                throw ApiException.conflict("To przeniesienie nie czeka na sprawdzenie");
            }
            if (moved) {
                line.done();
            }
            line.inMacro(null);
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Anulowanie (znacznik) zlecenia, którego makro jeszcze nie ruszyło albo się nie udało. */
    public StockTransferResponse cancel(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(transactionStatus -> {
            lock(storeId);
            StockTransfer transfer = load(storeId, id);
            switch (response(transfer).status()) {
                case "CANCELLED" -> {
                    return;
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je "
                        + "można tylko tam (Esc).");
                case "DONE" -> throw ApiException.conflict("Stan jest już przeniesiony w Mercalys");
                case "CHECK" -> throw ApiException.conflict(CHECK_FIRST);
                case "WAITING" -> macros.cancel(storeId, transfer.getMacroJobId(), userId);
                default -> {
                }
            }
            transfer.cancel(users.getReferenceById(userId));
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Przywróć”: zlecenie wraca jako nieudane i czeka na „Ponów”. */
    public StockTransferResponse restore(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            StockTransfer transfer = load(storeId, id);
            if (transfer.getCancelledAt() != null) {
                transfer.restore();
                transfer.failed("Zlecenie przywrócone: kliknij „Ponów”");
            }
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private StockTransferResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(load(storeId, id)));
    }

    /** Najnowsze zlecenie każdej z propozycji asystenta. */
    public Map<UUID, StockTransferResponse> forProposals(UUID storeId, Collection<UUID> proposalIds) {
        if (proposalIds.isEmpty()) {
            return Map.of();
        }
        return transaction.execute(status -> {
            Map<UUID, UUID> byProposal = new LinkedHashMap<>();
            for (StockTransferLine line : lines.findByProposals(storeId, proposalIds)) {
                byProposal.putIfAbsent(line.getProposalId(), line.getTransferId());
            }
            Map<UUID, StockTransferResponse> responses = transfers.findAllById(Set.copyOf(byProposal.values()))
                    .stream().collect(Collectors.toMap(StockTransfer::getId, this::response));
            Map<UUID, StockTransferResponse> result = new LinkedHashMap<>();
            byProposal.forEach((proposal, transfer) -> result.put(proposal, responses.get(transfer)));
            return result;
        });
    }

    private StockTransferResponse response(StockTransfer transfer) {
        AgentMacroApi.Job job = job(transfer);
        List<StockTransferResponse.Line> found = lines.findByTransferIdOrderByPosition(transfer.getId()).stream()
                .map(line -> mapper.toLine(line, state(line, job))).toList();
        String status = status(transfer, job,
                found.stream().map(StockTransferResponse.Line::state).collect(Collectors.toSet()));
        String failure = null;
        if (status.equals("FAILED") || status.equals("CHECK")) {
            failure = transfer.getFailure() != null ? transfer.getFailure()
                    : job != null && job.message() != null && !job.message().isBlank() ? job.message()
                            : "Makro nie skończyło (protokół w Agencie sklepu)";
        }
        return mapper.toResponse(transfer, status, failure, found, job);
    }

    /** Trwające makro ma pierwszeństwo przed anulowaniem: ktoś mógł je przywrócić w panelu aktywności komputera. */
    private static String status(StockTransfer transfer, AgentMacroApi.Job job, Set<String> states) {
        if (states.equals(Set.of("DONE"))) {
            return "DONE";
        }
        if (job != null && job.finishedAt() == null) {
            return job.status().equals(AgentMacroStatus.RUNNING.name()) ? "RUNNING" : "WAITING";
        }
        if (transfer.getCancelledAt() != null) {
            return "CANCELLED";
        }
        if (states.contains("UNKNOWN")) {
            return "CHECK";
        }
        return job == null && transfer.getFailure() == null ? "WAITING" : "FAILED";
    }

    /** Stan pary z wyniku makra; patrz {@link StockTransferMacro#progress}. */
    private static String state(StockTransferLine line, AgentMacroApi.Job job) {
        if (line.getDoneAt() != null) {
            return "DONE";
        }
        if (job == null || line.getMacroPosition() == null) {
            return "NOT_DONE";
        }
        if (job.finishedAt() == null) {
            return "PENDING";
        }
        if (job.status().equals(AgentMacroStatus.DONE.name())) {
            return "DONE";
        }
        return StockTransferMacro.progress(line.getMacroPosition(), job.stepsDone(), job.startedAt() != null).name();
    }

    private AgentMacroApi.Job job(StockTransfer transfer) {
        return transfer.getMacroJobId() == null ? null
                : macros.peek(transfer.getStoreId(), transfer.getMacroJobId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() == AgentMacroKind.STOCK_TRANSFER) {
            live.publish(event.storeId(), TOPIC, Map.of());
        }
    }

    /** Przeniesienia sklepu po kolei: ta sama para nie pójdzie do dwóch makr. */
    private void lock(UUID storeId) {
        products.lockForImport("stock-transfer:" + storeId);
    }

    private StockTransfer load(UUID storeId, UUID id) {
        return transfers.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia przeniesienia stanu"));
    }

    /** Artykuł z ceną netto ostatniego zakupu (bez przyjęcia: z kartoteki); zero i brak = nieznana. */
    private record Article(Product product, BigDecimal price) {

        StockTransferDraft.Side side(BigDecimal quantity) {
            return new StockTransferDraft.Side(product.getItm8(), product.getEan(), product.getName(),
                    product.getBrand(), product.getUnit(), product.getStock(), price, quantity);
        }
    }

    /** Artykuł po ITM8 albo dowolnym jego EAN-ie (jak przy promocjach); krótki ITM8 ma pierwszeństwo. */
    private Article article(UUID storeId, String code) {
        String digits = key(code);
        List<PromotionSetupArticle> found = digits.isEmpty() ? List.of()
                : articles.articles(storeId, List.of(digits)).stream()
                        .filter(article -> article.itm8() != null && !article.draft()).toList();
        PromotionSetupArticle match = found.stream().filter(one -> key(one.itm8()).equals(digits)).findFirst()
                .or(() -> found.stream().findFirst())
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu z kodem " + code));
        Product product = products.findByStoreIdAndItm8(storeId, match.itm8())
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu z kodem " + code));
        if (product.getEan() == null || product.getEan().isBlank()) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma w kartotece EAN-u");
        }
        BigDecimal price = match.lastPurchasePrice();
        return new Article(product, price == null || price.signum() <= 0 ? null : price);
    }

    private static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }

    private static BigDecimal quantity(Article article, BigDecimal value) {
        if (value.signum() <= 0) {
            throw ApiException.badRequest("Ilość musi być większa od zera");
        }
        String problem = StockTransferMacro.problem(new StockTransferMacro.Item(article.product().getEan(), value));
        if (problem != null) {
            throw ApiException.badRequest(problem);
        }
        return value;
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }
}
