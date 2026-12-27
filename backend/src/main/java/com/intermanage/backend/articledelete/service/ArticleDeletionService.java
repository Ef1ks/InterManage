package com.intermanage.backend.articledelete.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.articledelete.component.ArticleDeleteMacro;
import com.intermanage.backend.articledelete.dto.ArticleDeletionCreateRequest;
import com.intermanage.backend.articledelete.dto.ArticleDeletionDraft;
import com.intermanage.backend.articledelete.dto.ArticleDeletionResponse;
import com.intermanage.backend.articledelete.entity.ArticleDeletion;
import com.intermanage.backend.articledelete.entity.ArticleDeletionLine;
import com.intermanage.backend.articledelete.mapper.ArticleDeletionMapper;
import com.intermanage.backend.articledelete.repository.ArticleDeletionLineRepository;
import com.intermanage.backend.articledelete.repository.ArticleDeletionRepository;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.ScaleCode;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCodeLinkMacroService;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.promotion.component.ArticleLookup;
import com.intermanage.backend.sales.service.SalesReportService;
import com.intermanage.backend.stocktransfer.service.StockTransferService;
import com.intermanage.backend.stocktransfer.service.StockTransferService.Outgoing;

/**
 * Usunięcie artykułu z Mercalys zlecone asystentowi AI ({@link ArticleDeleteMacro}), a gdy osoba tego chce, dopięcie jego
 * kodów EAN do innego artykułu. Kody idą zwykłym zleceniem dopięcia z przeniesieniem ({@link ProductCodeLinkService}),
 * dopiero gdy makro potwierdzi usunięcie: wcześniej Mercalys nie przyjąłby kodu, który ma jeszcze stary artykuł.
 */
@Service
public class ArticleDeletionService {

    private static final Logger log = LoggerFactory.getLogger(ArticleDeletionService.class);
    static final String TOPIC = "article-deletions";
    /** Sprzedaż z tylu dni ostrzega, że artykuł jest jeszcze w użyciu. */
    private static final int SALES_DAYS = 30;
    private static final int TITLE_LENGTH = 200;

    private final ArticleDeletionRepository deletions;
    private final ArticleDeletionLineRepository lines;
    private final ArticleLookup articles;
    private final ProductRepository products;
    private final ProductCodeRepository productCodes;
    private final ProductCodeLinkService codeLinks;
    private final ProductCodeLinkMacroService codeLinkMacros;
    private final SalesReportService sales;
    private final StockTransferService transfers;
    private final AgentMacroService macros;
    private final AppUserRepository users;
    private final ArticleDeletionMapper mapper;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public ArticleDeletionService(ArticleDeletionRepository deletions, ArticleDeletionLineRepository lines,
            ArticleLookup articles, ProductRepository products, ProductCodeRepository productCodes,
            ProductCodeLinkService codeLinks, ProductCodeLinkMacroService codeLinkMacros, SalesReportService sales,
            StockTransferService transfers, AgentMacroService macros, AppUserRepository users, ArticleDeletionMapper mapper, LiveEvents live,
            TransactionTemplate transaction) {
        this.deletions = deletions;
        this.lines = lines;
        this.articles = articles;
        this.products = products;
        this.productCodes = productCodes;
        this.codeLinks = codeLinks;
        this.codeLinkMacros = codeLinkMacros;
        this.sales = sales;
        this.transfers = transfers;
        this.macros = macros;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
        this.transaction = transaction;
    }

    /**
     * Usunięcie do zatwierdzenia; nic nie zapisuje. {@code linkTo}: artykuł (EAN albo ITM8), który dostaje kody;
     * {@code linkCodes} puste = wszystkie kody EAN usuwanego bez kodów promocyjnych i kodów wagi sklepu.
     */
    public ArticleDeletionDraft draft(UUID storeId, String code, String linkTo, List<String> linkCodes) {
        Product product = product(storeId, code);
        List<String> warnings = new ArrayList<>();
        BigDecimal stock = product.getStock();
        if (stock != null && stock.signum() != 0) {
            warnings.add("Artykuł ma w kartotece stan " + plain(stock)
                    + switch (transfers.outgoing(storeId, product.getItm8())) {
                        case OPEN -> ". Jego przeniesienie jest w trakcie, usunięcie ruszy samo po nim";
                        case DONE -> ". Przeniesienie stanu jest już zrobione, kartoteka pokaże to po następnym raporcie";
                        default -> stock.signum() > 0 ? ". Najpierw przenieś go na właściwy artykuł" : "";
                    });
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        BigDecimal sold = sales.history(storeId, today.minusDays(SALES_DAYS), today, product.getItm8(), null, false,
                null).total().quantity();
        if (sold.signum() > 0) {
            warnings.add("Sprzedaż z ostatnich " + SALES_DAYS + " dni: " + plain(sold));
        }
        return new ArticleDeletionDraft(product.getItm8(), product.getEan(), product.getName(), product.getBrand(),
                stock, linkTo == null || linkTo.isBlank() ? null : link(storeId, product, linkTo, linkCodes), warnings);
    }

    private ArticleDeletionDraft.Link link(UUID storeId, Product product, String linkTo, List<String> asked) {
        ProductCodeLinkService.Target created = codeLinks.newArticle(storeId, linkTo);
        String target = created != null ? created.itm8() : product(storeId, linkTo).getItm8();
        if (target.equals(product.getItm8())) {
            throw ApiException.badRequest("Kody mają trafić do innego artykułu niż usuwany");
        }
        Set<String> own = codes(storeId, product);
        List<String> chosen = asked == null || asked.isEmpty() ? List.copyOf(own)
                : asked.stream().map(ProductCodeLinkService::linkCode).distinct().toList();
        if (chosen.isEmpty()) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma kodu EAN, który da się dopiąć gdzie "
                    + "indziej (kody od 20 i 24 nadaje sklep)");
        }
        for (String ean : chosen) {
            if (!own.contains(ean)) {
                throw ApiException.badRequest("Kodu " + ean + " nie ma przy artykule " + product.getName());
            }
            created = codeLinks.check(storeId, target, ean, true);
        }
        return new ArticleDeletionDraft.Link(created.itm8(), created.name(), created.brand(), created.isNew(), chosen);
    }

    /** Kody artykułu z kartoteki i multikodów, które da się dopiąć do innego. */
    private Set<String> codes(UUID storeId, Product product) {
        List<String> raw = new ArrayList<>(List.of(product.getEan()));
        productCodes.findCurrentByItm8s(storeId, List.of(product.getItm8())).stream()
                .filter(code -> code.getPriceFactor() == null || code.getPriceFactor().compareTo(BigDecimal.ONE) >= 0)
                .map(ProductCode::getEan).sorted().forEach(raw::add);
        Set<String> result = new LinkedHashSet<>();
        for (String code : raw) {
            try {
                String ean = ProductCodeLinkService.linkCode(code);
                if (ProductCodeLinkService.isOfficial(ean) || ScaleCode.isProducerTemplate(ean)) {
                    result.add(ean);
                }
            } catch (ApiException e) {
                // Kod ze złą cyfrą kontrolną: Mercalys nie przyjąłby go przy innym artykule.
            }
        }
        return result;
    }

    /** „Tak, usuń”: wszystkie artykuły w jednym makrze. Makro, które nie ruszy, zostawia powód i „Ponów”. */
    public ArticleDeletionResponse create(UUID storeId, ArticleDeletionCreateRequest body, UUID userId) {
        UUID id = transaction.execute(status -> {
            lock(storeId);
            List<UUID> proposals = body.items().stream().map(ArticleDeletionCreateRequest.Item::proposalId)
                    .filter(Objects::nonNull).toList();
            if (forProposals(storeId, proposals).values().stream()
                    .anyMatch(deletion -> !deletion.status().equals("CANCELLED"))) {
                throw ApiException.conflict("To usunięcie jest już zlecone");
            }
            List<ArticleDeletionDraft> drafts = body.items().stream()
                    .map(item -> draft(storeId, item.code(), item.linkTo(), item.linkCodes())).toList();
            Set<String> deleted = new HashSet<>();
            for (ArticleDeletionDraft draft : drafts) {
                if (!deleted.add(draft.itm8())) {
                    throw ApiException.badRequest("Artykuł " + draft.name() + " jest na liście dwa razy");
                }
            }
            for (ArticleDeletionDraft draft : drafts) {
                if (draft.link() != null && deleted.contains(draft.link().itm8())) {
                    throw ApiException.badRequest("Artykuł " + draft.link().name()
                            + " też jest do usunięcia, więc nie może dostać kodów");
                }
            }
            ArticleDeletion deletion = deletions.saveAndFlush(
                    new ArticleDeletion(storeId, users.getReferenceById(userId)));
            for (int index = 0; index < drafts.size(); index++) {
                lines.save(new ArticleDeletionLine(deletion.getId(), index + 1, body.items().get(index).proposalId(),
                        drafts.get(index)));
            }
            return deletion.getId();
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
            log.warn("Makro usunięcia artykułów {}", id, e);
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Nie udało się zlecić makra"));
        }
    }

    private void start(UUID storeId, UUID id, UUID userId) {
        lock(storeId);
        ArticleDeletion deletion = load(storeId, id);
        if (deletion.getCancelledAt() != null) {
            return;
        }
        AgentMacroApi.Job previous = job(deletion);
        if (previous != null && previous.finishedAt() == null) {
            return;
        }
        List<ArticleDeletionLine> waiting = lines.findByDeletionIdOrderByPosition(id).stream()
                .filter(line -> line.getOutcome() == null).toList();
        if (waiting.isEmpty()) {
            throw ApiException.conflict("Wszystkie artykuły są już usunięte");
        }
        List<Outgoing> outgoing = waiting.stream().map(line -> transfers.outgoing(storeId, line.getItm8())).toList();
        if (outgoing.contains(Outgoing.FAILED)) {
            throw ApiException.conflict("Stan artykułu " + waiting.get(outgoing.indexOf(Outgoing.FAILED)).getName()
                    + " nie jest przeniesiony. Ponów przeniesienie albo je anuluj, a potem ponów usunięcie");
        }
        if (outgoing.contains(Outgoing.OPEN)) {
            // Makro zleci afterMacro po przeniesieniu: artykuł ze stanem nie może zniknąć przed nim.
            deletion.sent(null);
            return;
        }
        for (int index = 0; index < waiting.size(); index++) {
            waiting.get(index).inMacro(index + 1);
        }
        String title = waiting.size() == 1 ? "Usunięcie artykułu: " + waiting.getFirst().getName()
                : "Usunięcie artykułów (" + waiting.size() + ")";
        deletion.sent(macros.articleDelete(storeId,
                title.length() <= TITLE_LENGTH ? title : title.substring(0, TITLE_LENGTH),
                ArticleDeleteMacro.build(waiting.stream().map(mapper::toItem).toList()), waiting.size(), userId).id());
        deletions.flush();
    }

    /** „Ponów”: nowe makro z artykułów, których usunięcia makro nie potwierdziło. */
    public ArticleDeletionResponse retry(UUID storeId, UUID id, UUID userId) {
        if (!get(storeId, id).status().equals("FAILED")) {
            throw ApiException.conflict("To zlecenie nie czeka na ponowienie");
        }
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Anulowanie (znacznik) zlecenia, którego makro jeszcze nie ruszyło albo się nie udało. */
    public ArticleDeletionResponse cancel(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(transactionStatus -> {
            lock(storeId);
            ArticleDeletion deletion = load(storeId, id);
            switch (response(deletion).status()) {
                case "CANCELLED" -> {
                    return;
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je "
                        + "można tylko tam (Esc).");
                case "DONE" -> throw ApiException.conflict("Artykuł jest już usunięty w Mercalys");
                case "WAITING" -> {
                    if (deletion.getMacroJobId() != null) {
                        macros.cancel(storeId, deletion.getMacroJobId(), userId);
                    }
                }
                default -> {
                }
            }
            deletion.cancel(users.getReferenceById(userId));
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Przywróć”: zlecenie wraca jako nieudane i czeka na „Ponów”. */
    public ArticleDeletionResponse restore(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            ArticleDeletion deletion = load(storeId, id);
            if (deletion.getCancelledAt() != null) {
                deletion.restore();
                deletion.failed("Zlecenie przywrócone: kliknij „Ponów”");
            }
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private ArticleDeletionResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(load(storeId, id)));
    }

    /** Najnowsze zlecenie każdej z propozycji asystenta. */
    public Map<UUID, ArticleDeletionResponse> forProposals(UUID storeId, Collection<UUID> proposalIds) {
        if (proposalIds.isEmpty()) {
            return Map.of();
        }
        return transaction.execute(status -> {
            Map<UUID, UUID> byProposal = new LinkedHashMap<>();
            for (ArticleDeletionLine line : lines.findByProposals(storeId, proposalIds)) {
                byProposal.putIfAbsent(line.getProposalId(), line.getDeletionId());
            }
            Map<UUID, ArticleDeletionResponse> responses = deletions.findAllById(Set.copyOf(byProposal.values()))
                    .stream().collect(Collectors.toMap(ArticleDeletion::getId, this::response));
            Map<UUID, ArticleDeletionResponse> result = new LinkedHashMap<>();
            byProposal.forEach((proposal, deletion) -> result.put(proposal, responses.get(deletion)));
            return result;
        });
    }

    private ArticleDeletionResponse response(ArticleDeletion deletion) {
        AgentMacroApi.Job job = job(deletion);
        boolean active = job != null && job.finishedAt() == null;
        List<ArticleDeletionLine> found = lines.findByDeletionIdOrderByPosition(deletion.getId());
        // Kody idą do dopięcia dopiero po usunięciu; wcześniejsze zlecenie tego kodu nie dotyczy tej linii.
        Map<String, ProductCodeLinkResponse> links = codeLinks.byEans(deletion.getStoreId(), found.stream()
                .filter(line -> line.getOutcome() != null).flatMap(line -> line.getLinkCodes().stream()).toList());
        List<ArticleDeletionResponse.Line> result = found.stream().map(line -> mapper.toLine(line,
                line.getOutcome() != null ? line.getOutcome().name() : active ? "PENDING" : "NOT_DONE",
                line.getLinkCodes().stream().map(links::get)
                        .filter(link -> link != null && link.itm8().equals(line.getLinkItm8())).map(mapper::toCode)
                        .toList())).toList();
        String status;
        if (found.stream().allMatch(line -> line.getOutcome() != null)) {
            status = "DONE";
        } else if (active) {
            // Trwające makro ma pierwszeństwo przed anulowaniem: ktoś mógł je przywrócić w panelu aktywności.
            status = job.status().equals(AgentMacroStatus.RUNNING.name()) ? "RUNNING" : "WAITING";
        } else if (deletion.getCancelledAt() != null) {
            status = "CANCELLED";
        } else {
            status = job == null && deletion.getFailure() == null ? "WAITING" : "FAILED";
        }
        String failure = !status.equals("FAILED") ? null
                : deletion.getFailure() != null ? deletion.getFailure()
                        : job.message() != null && !job.message().isBlank() ? job.message()
                                : "Makro nie skończyło (protokół w Agencie sklepu)";
        return mapper.toResponse(deletion, status, failure, result, job);
    }

    private AgentMacroApi.Job job(ArticleDeletion deletion) {
        return deletion.getMacroJobId() == null ? null
                : macros.peek(deletion.getStoreId(), deletion.getMacroJobId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() == AgentMacroKind.STOCK_TRANSFER) {
            Thread.ofVirtual().name("article-delete-after-" + event.jobId()).start(() -> {
                try {
                    afterTransfer(event.storeId());
                } catch (RuntimeException e) {
                    log.warn("Usunięcie artykułów po przeniesieniu stanu {}", event.jobId(), e);
                }
            });
            return;
        }
        if (event.kind() != AgentMacroKind.ARTICLE_DELETE) {
            return;
        }
        Thread.ofVirtual().name("article-delete-" + event.jobId()).start(() -> {
            try {
                settle(event.storeId(), event.jobId());
            } catch (RuntimeException e) {
                log.warn("Usunięcie artykułów po makrze {}", event.jobId(), e);
            }
        });
    }

    /** Usunięcia, które czekały na przeniesienie stanu: ruszają, a gdy się nie udało, zostają z powodem i „Ponów”. */
    private void afterTransfer(UUID storeId) {
        Map<UUID, UUID> waiting = transaction.execute(status -> deletions
                .findByStoreIdAndMacroJobIdIsNullAndFailureIsNullAndCancelledAtIsNull(storeId).stream()
                .collect(Collectors.toMap(ArticleDeletion::getId, deletion -> deletion.getCreatedBy().getId())));
        waiting.forEach((id, userId) -> send(storeId, id, userId));
        if (!waiting.isEmpty()) {
            live.publish(storeId, TOPIC, Map.of());
        }
    }

    /** Artykuły z kroków, które makro skończyło, są usunięte; ich kody idą teraz do dopięcia, wszystkie jednym makrem. */
    private void settle(UUID storeId, UUID jobId) {
        record Done(UUID userId, List<ArticleDeletionLine> lines) {
        }
        Done done = transaction.execute(status -> {
            lock(storeId);
            ArticleDeletion deletion = deletions.findByMacroJobId(jobId).orElse(null);
            if (deletion == null) {
                return null;
            }
            AgentMacroApi.Job job = macros.peek(storeId, jobId);
            int finished = job.status().equals(AgentMacroStatus.DONE.name()) ? Integer.MAX_VALUE
                    : job.stepsDone() == null ? 0 : job.stepsDone();
            List<ArticleDeletionLine> gone = lines.findByDeletionIdOrderByPosition(deletion.getId()).stream()
                    .filter(line -> line.getOutcome() == null && line.getMacroPosition() != null
                            && line.getMacroPosition() <= finished).toList();
            gone.forEach(line -> line.done(ArticleDeleteMacro.outcome(line.getItm8(), job.message())));
            return new Done(deletion.getCreatedBy().getId(), gone);
        });
        if (done == null) {
            return;
        }
        boolean linked = false;
        for (ArticleDeletionLine line : done.lines()) {
            if (line.getLinkItm8() != null) {
                linked |= link(storeId, line, done.userId());
            }
        }
        live.publish(storeId, TOPIC, Map.of());
        if (linked) {
            codeLinkMacros.start(storeId, done.userId());
        }
    }

    /** Zlecenia dopięcia kodów usuniętego artykułu, wszystkie albo żadne. */
    private boolean link(UUID storeId, ArticleDeletionLine line, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> {
                Map<String, BigDecimal> packs = new LinkedHashMap<>();
                productCodes.findCurrentByItm8s(storeId, List.of(line.getItm8())).stream()
                        .filter(code -> code.getSalePack() != null && code.getSalePack().signum() > 0)
                        .forEach(code -> packs.put(ArticleDeleteMacro.key(code.getEan()), code.getSalePack()));
                line.getLinkCodes().forEach(ean -> codeLinks.create(storeId, line.getLinkItm8(), ean, false,
                        packs.get(ArticleDeleteMacro.key(ean)), null, true, userId));
            });
            return true;
        } catch (RuntimeException e) {
            if (!(e instanceof ApiException)) {
                log.warn("Dopięcie kodów po usunięciu artykułu {}", line.getItm8(), e);
            }
            String reason = e instanceof ApiException ? e.getMessage() : "Nie udało się zlecić dopięcia";
            transaction.executeWithoutResult(status -> lines.findById(line.getId()).orElseThrow().linkFailed(reason));
            return false;
        }
    }

    /** Usunięcia sklepu po kolei: ta sama propozycja nie pójdzie do dwóch makr. */
    private void lock(UUID storeId) {
        products.lockForImport("article-delete:" + storeId);
    }

    private ArticleDeletion load(UUID storeId, UUID id) {
        return deletions.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia usunięcia artykułu"));
    }

    /** Artykuł po ITM8 albo dowolnym jego EAN-ie, też czekający na raport kartoteki. */
    private Product product(UUID storeId, String code) {
        return articles.find(storeId, code).product();
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
