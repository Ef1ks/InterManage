package com.intermanage.backend.stocktransfer.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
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
import com.intermanage.backend.document.dto.GratisArticleItem;
import com.intermanage.backend.document.service.DocumentGratisArticleService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.promotion.component.ArticleLookup;
import com.intermanage.backend.stocktransfer.dto.StockTransferCreateRequest;
import com.intermanage.backend.stocktransfer.dto.StockTransferDraft;
import com.intermanage.backend.stocktransfer.dto.StockTransferResponse;
import com.intermanage.backend.stocktransfer.entity.StockTransfer;
import com.intermanage.backend.stocktransfer.entity.StockTransferLine;
import com.intermanage.backend.stocktransfer.mapper.StockTransferMapper;
import com.intermanage.backend.stocktransfer.repository.StockTransferLineRepository;
import com.intermanage.backend.stocktransfer.repository.StockTransferRepository;
import com.intermanage.backend.transfernote.component.TransferArticles;

/**
 * Przeniesienie stanu z jednego artykułu na drugi zlecone asystentowi AI: 1:1 albo w proporcji (1 szt. za 100 zł na
 * 20 szt. po 5 zł). Wartość FIFO przenosi Mercalys, więc każda para idzie osobnym przesunięciem
 * ({@link StockTransferMacro}). Wyjątek to gratisy: jeden artykuł na minus i kilka na plus w jednym przesunięciu.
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
    /** Starsze nieudane przeniesienie nie zatrzymuje usunięcia artykułu. */
    private static final Duration OUTGOING_AGE = Duration.ofDays(1);
    /** Artykuły na plusie w jednym przesunięciu. */
    private static final int MAX_TARGETS = 50;
    /** Cena jednostki po przeniesieniu tyle razy inna od ceny zakupu artykułu wygląda na pomyłkę w ilości. */
    private static final BigDecimal COST_RATIO = new BigDecimal("1.5");

    private final StockTransferRepository transfers;
    private final StockTransferLineRepository lines;
    private final ArticleLookup articles;
    private final ProductRepository products;
    private final AgentMacroService macros;
    private final AppUserRepository users;
    private final StockTransferMapper mapper;
    private final TransferArticles matching;
    private final DocumentGratisArticleService gratis;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public StockTransferService(StockTransferRepository transfers, StockTransferLineRepository lines,
            ArticleLookup articles, ProductRepository products, AgentMacroService macros,
            AppUserRepository users, StockTransferMapper mapper, TransferArticles matching,
            DocumentGratisArticleService gratis, LiveEvents live, TransactionTemplate transaction) {
        this.transfers = transfers;
        this.lines = lines;
        this.articles = articles;
        this.products = products;
        this.macros = macros;
        this.users = users;
        this.mapper = mapper;
        this.matching = matching;
        this.gratis = gratis;
        this.live = live;
        this.transaction = transaction;
    }

    /**
     * Artykuł na plusie: {@code code} albo {@code name} (nazwa z dokumentu; niepewną wskazuje osoba). {@code quantity}
     * pusta: przy jednym artykule 1:1, przy kilku nieczytelna i wpisuje ją osoba.
     */
    public record Target(String code, String name, BigDecimal quantity, String note) {

        public Target(String code, BigDecimal quantity) {
            this(code, null, quantity, null);
        }
    }

    /**
     * Jedno przesunięcie do zatwierdzenia; nic nie zapisuje. Przy jednym artykule na plusie {@code fromQuantity} puste =
     * cały stan z kartoteki, a ilość na plusie pusta = tyle samo (1:1). Przy kilku artykułach na plusie (gratisy) ilość
     * na minusie jest wymagana. Puste {@code from}: artykuł z listy gratisów sklepu (Przeniesienia
     * stanów), a gdy jest ich kilka, wybiera osoba.
     */
    public StockTransferDraft draft(UUID storeId, String from, BigDecimal fromQuantity, List<Target> to) {
        if (to.isEmpty()) {
            throw ApiException.badRequest("Podaj artykuł, który dostaje stan");
        }
        if (to.size() > MAX_TARGETS) {
            throw ApiException.badRequest("Jedno przeniesienie obejmuje najwyżej " + MAX_TARGETS
                    + " artykułów na plusie");
        }
        boolean many = to.size() > 1;
        boolean open = from == null || from.isBlank();
        if ((many || open) && fromQuantity == null) {
            throw ApiException.badRequest("Podaj ilość na minusie");
        }
        List<GratisArticleItem> choice = open ? gratis.list(storeId) : List.of();
        if (open && choice.size() != 1) {
            return openSource(storeId, choice, fromQuantity, to);
        }
        Article source = article(storeId, open ? choice.getFirst().itm8() : from);
        BigDecimal stock = source.product().getStock();
        if (fromQuantity == null && (stock == null || stock.signum() <= 0)) {
            throw ApiException.conflict("Artykuł " + source.product().getName() + " nie ma w kartotece stanu na plusie. "
                    + "Podaj ilość do przeniesienia");
        }
        BigDecimal taken = quantity(source, fromQuantity == null ? stock : fromQuantity);
        List<StockTransferDraft.Side> given = targets(storeId, source.product(), many ? null : taken, to);
        BigDecimal value = source.price() == null ? null
                : source.price().multiply(taken).setScale(2, RoundingMode.HALF_UP);
        boolean counted = given.stream().allMatch(side -> side.quantity() != null);
        BigDecimal unitCost = source.price() == null || !counted ? null : source.price().multiply(taken).divide(
                given.stream().map(StockTransferDraft.Side::quantity).reduce(BigDecimal.ZERO, BigDecimal::add), 4,
                RoundingMode.HALF_UP);
        List<String> warnings = new ArrayList<>();
        // Artykuł gratisowy z założenia jest na minusie.
        if (!many && stock != null && stock.compareTo(taken) < 0) {
            warnings.add("W kartotece stan " + source.product().getName() + " to " + plain(stock)
                    + ", więc po przeniesieniu zejdzie poniżej zera");
        }
        // Przy gratisach jednostka wychodzi za grosze, a różne artykuły mają różne ceny: porównanie tylko dla pary.
        BigDecimal price = given.getFirst().purchasePrice();
        if (!many && unitCost != null && price != null && (unitCost.compareTo(price.multiply(COST_RATIO)) > 0
                || unitCost.multiply(COST_RATIO).compareTo(price) < 0)) {
            warnings.add("Jednostka wyjdzie po ok. " + money(unitCost) + " zł, a ostatni zakup tego artykułu to "
                    + money(price) + " zł. Sprawdź ilości (przy gratisach to normalne)");
        }
        return new StockTransferDraft(source.side(taken), given.getFirst(), given.subList(1, given.size()), value,
                unitCost, warnings);
    }

    /** Kilka artykułów na liście gratisów sklepu: wybiera osoba. Przy pustej liście szuka w kartotece. */
    private StockTransferDraft openSource(UUID storeId, List<GratisArticleItem> choice, BigDecimal fromQuantity, List<Target> to) {
        if (fromQuantity.signum() <= 0) {
            throw ApiException.badRequest("Ilość musi być większa od zera");
        }
        StockTransferDraft.Side from = new StockTransferDraft.Side(null, null, null, null, null, null, null,
                fromQuantity, "Artykuł gratisowy", null, choice.stream().map(mapper::toCandidate).toList());
        List<StockTransferDraft.Side> given = targets(storeId, null, to.size() > 1 ? null : fromQuantity, to);
        return new StockTransferDraft(from, given.getFirst(), given.subList(1, given.size()), null, null,
                choice.isEmpty() ? List.of("Lista artykułów gratisowych sklepu jest pusta. Ustaw ją w dokumentach, w "
                        + "przeniesieniach stanów") : List.of());
    }

    /** {@code missing}: ilość tam, gdzie jej nie podano ({@code null} = wpisze osoba). */
    private List<StockTransferDraft.Side> targets(UUID storeId, Product source, BigDecimal missing, List<Target> to) {
        Set<String> used = new HashSet<>();
        if (source != null) {
            used.add(source.getItm8());
        }
        List<StockTransferDraft.Side> given = new ArrayList<>();
        for (Target one : to) {
            BigDecimal wanted = one.quantity() == null ? missing : one.quantity();
            if (wanted != null && wanted.signum() <= 0) {
                throw ApiException.badRequest("Ilość musi być większa od zera");
            }
            String code = one.code();
            if (code == null || code.isBlank()) {
                TransferArticles.Match match = matching.match(storeId, null, List.of(one.name()));
                // Artykuł, który już jest w tym przeniesieniu, to raczej inny towar o podobnej nazwie: wybiera osoba.
                if (match.product() == null || used.contains(match.product().getItm8())) {
                    given.add(open(one.name(), wanted, one.note(), match.product() == null ? match.candidates()
                            : List.of(match.product())));
                    continue;
                }
                code = match.product().getItm8();
            }
            Article target = article(storeId, code);
            if (!used.add(target.product().getItm8())) {
                throw ApiException.badRequest(source != null && target.product().getItm8().equals(source.getItm8())
                        ? "To ten sam artykuł: " + source.getName()
                        : "Artykuł " + target.product().getName() + " jest na plusie dwa razy: podaj go raz z sumą ilości");
            }
            given.add(target.side(wanted == null ? null : quantity(target, wanted), one.name(), one.note()));
        }
        return given;
    }

    private StockTransferDraft.Side open(String name, BigDecimal quantity, String note, List<Product> candidates) {
        return new StockTransferDraft.Side(null, null, null, null, null, null, null, quantity, name, note,
                candidates.stream().map(mapper::toCandidate).toList());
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
            if (body.items().stream().mapToInt(item -> 2 + others(item).size()).sum() > StockTransferMacro.MAX_ITEMS) {
                throw ApiException.badRequest("Naraz można przenieść stan najwyżej " + StockTransferMacro.MAX_ITEMS
                        + " artykułów");
            }
            StockTransfer transfer = transfers.saveAndFlush(
                    new StockTransfer(storeId, Boolean.TRUE.equals(body.print()), users.getReferenceById(userId)));
            int position = 0;
            for (StockTransferCreateRequest.Item item : body.items()) {
                List<Target> targets = new ArrayList<>(List.of(new Target(item.to(), item.toQuantity())));
                others(item).forEach(other -> targets.add(new Target(other.code(), other.quantity())));
                lines.save(new StockTransferLine(transfer.getId(), ++position, item.proposalId(),
                        draft(storeId, item.from(), item.fromQuantity(), targets)));
            }
            return transfer.getId();
        });
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private static List<StockTransferCreateRequest.Target> others(StockTransferCreateRequest.Item item) {
        return item.others() == null ? List.of() : item.others();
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
        String macro = StockTransferMacro.build(waiting.stream().map(StockTransferService::items).toList(),
                transfer.isPrint());
        transfer.sent(macros.stockTransfer(storeId, title(waiting), macro, id.toString(), waiting.size(), null, userId)
                .id());
        transfers.flush();
    }

    /** Artykuły jednej operacji: najpierw minus, potem wszystkie plusy. */
    private static List<StockTransferMacro.Item> items(StockTransferLine line) {
        List<StockTransferMacro.Item> items = new ArrayList<>();
        items.add(new StockTransferMacro.Item(line.getFromEan(), line.getFromQuantity().negate()));
        items.add(new StockTransferMacro.Item(line.getToEan(), line.getToQuantity()));
        line.getOthers().forEach(other -> items.add(new StockTransferMacro.Item(other.getEan(), other.getQuantity())));
        return items;
    }

    private static String title(List<StockTransferLine> waiting) {
        if (waiting.size() > 1) {
            return "Przeniesienie stanów (" + waiting.size() + ")";
        }
        StockTransferLine line = waiting.getFirst();
        String title = "Przeniesienie stanu: " + plain(line.getFromQuantity()) + " × " + line.getFromName() + " → "
                + (line.getOthers().isEmpty() ? plain(line.getToQuantity()) + " × " + line.getToName()
                        : "artykuły na plusie: " + (line.getOthers().size() + 1));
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

    /** Ostatnie przeniesienie stanu z artykułu: brak, w trakcie, zrobione albo niepewne i nieudane. */
    public enum Outgoing {
        NONE, OPEN, DONE, FAILED
    }

    /** Stan najnowszego (z ostatniej doby, nieanulowanego) przeniesienia stanu z tego artykułu. */
    public Outgoing outgoing(UUID storeId, String itm8) {
        return transaction.execute(status -> lines.findOutgoing(storeId, itm8, Instant.now().minus(OUTGOING_AGE))
                .stream().findFirst()
                .map(line -> switch (state(line, job(load(storeId, line.getTransferId())))) {
                    case "PENDING" -> Outgoing.OPEN;
                    case "DONE" -> Outgoing.DONE;
                    default -> Outgoing.FAILED;
                }).orElse(Outgoing.NONE));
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
            return side(quantity, null, null);
        }

        StockTransferDraft.Side side(BigDecimal quantity, String readName, String note) {
            return new StockTransferDraft.Side(product.getItm8(), product.getEan(), product.getName(),
                    product.getBrand(), product.getUnit(), product.getStock(), price, quantity, readName, note,
                    List.of());
        }
    }

    /** Artykuł po ITM8 albo dowolnym jego EAN-ie, też czekający na raport kartoteki. */
    private Article article(UUID storeId, String code) {
        ArticleLookup.Found found = articles.find(storeId, code);
        BigDecimal price = found.prices().lastPurchasePrice();
        return new Article(found.product(), price == null || price.signum() <= 0 ? null : price);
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
