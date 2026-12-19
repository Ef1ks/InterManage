package com.intermanage.backend.newarticle.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.component.ProductFileMacro;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.PendingLabelsMacroService;
import com.intermanage.backend.agent.service.ProductFileMacroService;
import com.intermanage.backend.agent.service.StoreAgentService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.ArticleName;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.dataentry.dto.ProductFileRequest;
import com.intermanage.backend.dataentry.service.DataEntryProductFileService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.newarticle.dto.NewArticleRequest;
import com.intermanage.backend.newarticle.dto.NewArticleResponse;
import com.intermanage.backend.newarticle.dto.NewArticleResponse.Status;
import com.intermanage.backend.newarticle.entity.NewArticle;
import com.intermanage.backend.newarticle.entity.NewArticleStage;
import com.intermanage.backend.newarticle.mapper.NewArticleMapper;
import com.intermanage.backend.newarticle.repository.NewArticleRepository;
import com.intermanage.backend.newarticle.repository.NewArticleRepository.FileState;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.plucard.component.PluCodesMacro;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.repository.DepositKindRepository;
import com.intermanage.backend.product.repository.ProductDraftRepository;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.entity.StoreFileQueueItem;
import com.intermanage.backend.store.repository.StoreFileQueueRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Założenie kartoteki jednego towaru bez faktury, razem z kaucją albo kodem PLU. Droga jak przy Przyjęciu dostaw: plik
 * nowych artykułów przez agenta do folderu sklepu, makro {@code PRODUCT_FILES} wczytuje go do Mercalys, a po nim idzie
 * makro karty: {@code PLU_CODES} (towar na wagę, też z kaucją) albo {@code DEPOSIT}. Na końcu, także bez kaucji i wagi,
 * makro {@code PENDING_LABELS} drukuje oczekujące etykiety i wysyła ceny na kasy. Artykuły wczytane jednym makrem idą
 * dalej razem: jedno makro kaucji, jedno makro PLU na każde ustawienie wagi i ceny raz, po ostatniej karcie. Etap,
 * który się nie udał, można ponowić albo potwierdzić jako zrobiony ręcznie.
 */
@Service
public class NewArticleService {

    private static final Logger log = LoggerFactory.getLogger(NewArticleService.class);
    private static final int LIST_LIMIT = 100;
    private static final int NAME_LENGTH = 30;
    private static final int EAN_LENGTH = 13;
    private static final int SHORT_EAN_LENGTH = 8;
    private static final String FILE_LABEL = "Nowe i zmienione artykuły";
    /** Stawki, które makro nowych artykułów umie ustawić w Mercalys. */
    static final Set<Integer> VAT_RATES = Set.of(5, 8, 23);
    /** Typ PLU na wagę. */
    private static final String WEIGHED_PLU = "2";
    private static final String PIECE_PLU = "1";
    private static final String PRICES_MACRO = "Makro etykiet i cen na kasy: ";

    private final NewArticleRepository articles;
    private final NewArticleCalculationService calculations;
    private final NewArticleMapper mapper;
    private final ProductCodeLinkService codeLinks;
    private final ProductDraftRepository drafts;
    private final NomenclatureRepository nomenclatures;
    private final SupplierRepository suppliers;
    private final DepositKindRepository depositKinds;
    private final AppUserRepository users;
    private final DataEntryService dataEntry;
    private final DataEntryProductFileService productFiles;
    private final StoreFileQueueService fileQueue;
    private final StoreFileQueueRepository fileItems;
    private final StoreAgentService agents;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final ProductFileMacroService productFileMacros;
    private final PendingLabelsMacroService pendingLabels;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public NewArticleService(NewArticleRepository articles, NewArticleCalculationService calculations,
            NewArticleMapper mapper, ProductCodeLinkService codeLinks, ProductDraftRepository drafts,
            NomenclatureRepository nomenclatures, SupplierRepository suppliers,
            DepositKindRepository depositKinds, AppUserRepository users, DataEntryService dataEntry,
            DataEntryProductFileService productFiles, StoreFileQueueService fileQueue,
            StoreFileQueueRepository fileItems, StoreAgentService agents, AgentMacroService macros,
            AgentMacroJobRepository jobs, ProductFileMacroService productFileMacros, PendingLabelsMacroService pendingLabels, LiveEvents live,
            TransactionTemplate transaction) {
        this.articles = articles;
        this.calculations = calculations;
        this.mapper = mapper;
        this.codeLinks = codeLinks;
        this.drafts = drafts;
        this.nomenclatures = nomenclatures;
        this.suppliers = suppliers;
        this.depositKinds = depositKinds;
        this.users = users;
        this.dataEntry = dataEntry;
        this.productFiles = productFiles;
        this.fileQueue = fileQueue;
        this.fileItems = fileItems;
        this.agents = agents;
        this.macros = macros;
        this.jobs = jobs;
        this.productFileMacros = productFileMacros;
        this.pendingLabels = pendingLabels;
        this.live = live;
        this.transaction = transaction;
    }

    /** Zakładane i ostatnio założone kartoteki sklepu, najpierw niedokończone. */
    public List<NewArticleResponse> list(UUID storeId) {
        return transaction.execute(status -> responses(articles.findActive(storeId, Limit.of(LIST_LIMIT))));
    }

    /** Zlecenie kalkulacji z kalkulatora cen, dopóki nie dostanie ona założonego artykułu; najwyżej jedno. */
    public List<NewArticleResponse> forCalculation(UUID storeId, UUID calculationId) {
        return transaction.execute(status -> responses(articles.findForCalculation(storeId, calculationId)));
    }

    /** Czy zlecenie powstało z kalkulacji: wtedy wystarcza uprawnienie kalkulatora cen (@PreAuthorize). */
    public boolean fromCalculation(UUID storeId, UUID id) {
        return articles.existsByIdAndStoreIdAndCalculationIdIsNotNull(id, storeId);
    }

    /** Zlecenia do propozycji asystenta: po propozycji albo EAN-ie (ten sam towar z innej rozmowy), od najnowszego. */
    public List<NewArticleResponse> forProposals(UUID storeId, Collection<UUID> proposalIds, Collection<String> eans) {
        if (proposalIds.isEmpty()) {
            return List.of();
        }
        return transaction.execute(status -> responses(articles.findForProposals(storeId, proposalIds,
                eans.isEmpty() ? List.of("") : eans)));
    }

    /** Czy towaru z tym kodem ({@code ean} na 13 cyfrach) naprawdę nie ma w sklepie; przeszkoda to 409 z powodem. */
    public void requireNew(UUID storeId, String ean) {
        transaction.executeWithoutResult(status -> check(storeId, ean, null));
    }

    private void check(UUID storeId, String ean, UUID except) {
        codeLinks.owners(storeId, ean).stream().findFirst().ifPresent(owner -> {
            throw ApiException.conflict("Kod " + ean + " ma już artykuł " + owner.name() + " (ITM8 " + owner.itm8()
                    + ")");
        });
        ProductCodeLinkResponse link = codeLinks.byEans(storeId, List.of(ean)).get(ean);
        if (link != null && link.status() != ProductCodeLinkResponse.Status.DONE) {
            throw ApiException.conflict("Kod " + ean + " czeka na dopięcie do artykułu " + link.name());
        }
        articles.findOpenByEan(storeId, ean).stream().filter(open -> !open.getId().equals(except)).findFirst()
                .ifPresent(open -> {
                    throw ApiException.conflict("Kartoteka z kodem " + ean + " jest już zakładana: " + open.getName());
                });
        if (!drafts.findPendingByEans(storeId, List.of(ean.replaceFirst("^0+", ""))).isEmpty()) {
            throw ApiException.conflict("Artykuł z kodem " + ean
                    + " jest już założony w programie sklepu, czeka na raport kartoteki");
        }
    }

    public NewArticleResponse create(UUID storeId, NewArticleRequest request, UUID userId) {
        if (!agents.enabled(storeId)) {
            throw ApiException.conflict("Sklep nie ma włączonego agenta, więc serwer nie zapisze pliku na komputerze "
                    + "sklepu. Załóż artykuł we Wprowadzaniu danych");
        }
        String name = Measure.plain(ArticleName.withoutDots(request.name())).strip();
        if (name.isEmpty() || name.length() > NAME_LENGTH) {
            throw ApiException.badRequest("Nazwa musi mieć od 1 do " + NAME_LENGTH + " znaków");
        }
        if (VAT_RATES.stream().noneMatch(rate -> request.vatPercent().compareTo(BigDecimal.valueOf(rate)) == 0)) {
            throw ApiException.badRequest("Stawka VAT to 5%, 8% albo 23%");
        }
        return transaction.execute(status -> {
            articles.lock("new-article:" + storeId);
            boolean byPiece = false;
            if (request.calculationId() != null) {
                byPiece = calculations.requireNew(storeId, request.calculationId()).getPieceCount() != null;
                if (!request.weighed() || request.depositCode() != null) {
                    throw ApiException.badRequest("Wyrób z kalkulacji zakłada się z kodem PLU i bez kaucji");
                }
                if (!NewArticleCalculationService.isFinished(request.subfamilyCode())) {
                    String message = "Wybierz podrodzinę z działu 24, 36 albo 46";
                    throw ApiException.badRequest(message).withProperty("errors", Map.of("subfamilyCode", message));
                }
            }
            Supplier supplier = suppliers.findInStore(storeId, request.supplierId())
                    .orElseThrow(() -> ApiException.badRequest("Nie znaleziono dostawcy w tym sklepie"));
            if (ProductFileMacro.supplierCode(supplier.getCode()) == null) {
                throw ApiException.badRequest("Dostawca " + supplier.getName()
                        + " nie ma numeru w programie sklepu. Wybierz innego");
            }
            if (nomenclatures.findByStoreIdAndCodeIn(storeId, List.of(request.subfamilyCode())).isEmpty()) {
                throw ApiException.badRequest("Podrodziny " + request.subfamilyCode()
                        + " nie ma w nomenklaturze sklepu");
            }
            if (request.depositCode() != null && depositKinds.findAllByStore(storeId).stream()
                    .noneMatch(kind -> kind.getCode() == request.depositCode())) {
                throw ApiException.badRequest("Kodu kaucji " + request.depositCode()
                        + " nie ma na liście opakowań zwrotnych");
            }
            String ean = request.weighed() ? freeScaleCode(storeId) : packageCode(storeId, request.ean());
            NewArticle article = articles.saveAndFlush(new NewArticle(storeId, ean, name, request, byPiece, supplier,
                    users.getReferenceById(userId)));
            queueFile(article, userId);
            articles.flush();
            publish(storeId);
            return response(article);
        });
    }

    private String freeScaleCode(UUID storeId) {
        Set<String> taken = Set.copyOf(articles.findScaleEans(storeId));
        return dataEntry.freeScaleCodes(storeId).stream().filter(code -> !taken.contains(code)).findFirst()
                .orElseThrow(() -> ApiException.conflict("Nie ma wolnych kodów 24 dla towaru na wagę"));
    }

    private String packageCode(UUID storeId, String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.badRequest("Podaj kod EAN z opakowania albo zaznacz towar na wagę");
        }
        String ean = ProductCodeLinkService.normalize(raw);
        if (!ProductCodeLinkService.isOfficial(ean)) {
            throw ApiException.badRequest("Kod " + ean + " to kod wagi albo sklepu (zaczyna się od 2). "
                    + "Zaznacz towar na wagę, a serwer nada wolny kod");
        }
        check(storeId, ean, null);
        return ean;
    }

    private void queueFile(NewArticle article, UUID userId) {
        String code = programCode(article.getEan());
        DataEntryService.ExportFile file = productFiles.file(article.getStoreId(), new ProductFileRequest(
                article.getSupplier().getId(), null, null, "NOWY " + code, List.of(new ProductFileRequest.Row(code,
                        article.getName(), article.getBrand(), article.getUnit(), article.getNetContent(),
                        article.getPurchasePrice(), article.getVatPercent(), article.getSalePrice(),
                        article.getSubfamilyCode(), null, null, null))));
        article.fileQueued(fileQueue.add(article.getStoreId(), DefaultFolders.PRODUCT_FILE, FILE_LABEL,
                "nowy-artykul:" + article.getId(), "Nowy artykuł " + article.getName(), file.fileName(),
                file.content(), userId).id());
    }

    /** Kod jak na opakowaniu: EAN-8 ma 8 cyfr, dłuższe 13. */
    private static String programCode(String ean) {
        String digits = ean.replaceFirst("^0+", "");
        int length = digits.length() <= SHORT_EAN_LENGTH ? SHORT_EAN_LENGTH : EAN_LENGTH;
        return "0".repeat(length - digits.length()) + digits;
    }

    /** Koniec makra sklepu: artykuł wczytany → kaucja albo PLU → ceny na kasy → gotowe. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PRODUCT_FILES && event.kind() != AgentMacroKind.DEPOSIT
                && event.kind() != AgentMacroKind.PLU_CODES && event.kind() != AgentMacroKind.PENDING_LABELS) {
            return;
        }
        Thread.ofVirtual().name("new-article-" + event.jobId()).start(() -> {
            try {
                if (event.kind() == AgentMacroKind.PRODUCT_FILES) {
                    afterFile(event);
                } else if (event.kind() == AgentMacroKind.PENDING_LABELS) {
                    afterPrices(event);
                } else {
                    afterCard(event);
                }
            } catch (RuntimeException e) {
                log.warn("Nowy artykuł po makrze {}", event.jobId(), e);
            }
        });
    }

    private void afterFile(AgentMacroService.MacroEnded event) {
        List<UUID> ids = articles.findIdsByFileJob(event.jobId());
        if (event.status() == AgentMacroStatus.DONE) {
            loaded(event.storeId(), ids);
            return;
        }
        ids.forEach(id -> update(event.storeId(), id, article -> article.failed("Makro nowych artykułów: "
                + reason(event.status()))));
    }

    private void afterCard(AgentMacroService.MacroEnded event) {
        List<UUID> ids = articles.findIdsByCardJob(event.jobId());
        if (ids.isEmpty()) {
            return;
        }
        AgentMacroJob job = jobs.findById(event.jobId()).orElseThrow();
        // Makro, które stanęło na jednym artykule, wcześniejsze już skończyło.
        Set<String> finished = Set.copyOf(MacroSteps.finished(job.getMacro(), job.getStepsDone()));
        for (UUID id : ids) {
            update(event.storeId(), id, article -> {
                if (event.status() == AgentMacroStatus.DONE
                        || finished.contains(PluCodesMacro.step(programCode(article.getEan())))) {
                    article.cardReady();
                } else {
                    article.failed(cardMacro(article) + reason(event.status()));
                }
            });
        }
        startPrices(event.storeId());
    }

    private void afterPrices(AgentMacroService.MacroEnded event) {
        for (UUID id : articles.findIdsByPricesJob(event.jobId())) {
            update(event.storeId(), id, article -> {
                if (event.status() == AgentMacroStatus.DONE) {
                    article.done();
                } else {
                    article.failed(PRICES_MACRO + reason(event.status()));
                }
            });
        }
    }

    private static String cardMacro(NewArticle article) {
        return article.isWeighed() ? "Makro kodu PLU: " : "Makro kaucji: ";
    }

    private static String reason(AgentMacroStatus status) {
        return switch (status) {
            case CANCELLED -> "anulowane";
            case NO_COMPUTER -> "brak wolnego komputera sklepu";
            default -> "błąd (protokół makra w Agencie sklepu)";
        };
    }

    /** Artykuły są w programie sklepu: od razu makra kart, a bez kaucji i wagi ceny na kasy. */
    private void loaded(UUID storeId, List<UUID> ids) {
        ids.forEach(id -> update(storeId, id, NewArticle::articleLoaded));
        startCards(storeId, ids);
        startPrices(storeId);
    }

    /** Makro karty: kaucje ({@code weighed} = false) albo PLU z ustawieniami, które makro ma jedne dla wszystkich. */
    private record CardGroup(boolean weighed, boolean byPiece, String section, String labelFormat, Integer shelfLifeDays) {
    }

    /** Jedno makro kaucji i jedno makro PLU na każde ustawienie wagi, a nie osobne na artykuł. */
    private void startCards(UUID storeId, List<UUID> ids) {
        Map<CardGroup, List<UUID>> groups = new LinkedHashMap<>();
        transaction.executeWithoutResult(status -> ids.stream().map(id -> find(storeId, id))
                .filter(article -> article.getStage() == NewArticleStage.CARD)
                .forEach(article -> groups.computeIfAbsent(new CardGroup(article.isWeighed(), article.isByPiece(),
                        article.getPluSection(),
                        article.getLabelFormat(), article.getShelfLifeDays()), key -> new ArrayList<>())
                        .add(article.getId())));
        groups.forEach((group, members) -> startCardMacro(storeId, group, members));
    }

    /** Osobna transakcja: zlecenie, którego kolejka makr nie przyjmie, nie cofa wczytania artykułów. */
    private void startCardMacro(UUID storeId, CardGroup group, List<UUID> ids) {
        try {
            transaction.executeWithoutResult(status -> {
                List<NewArticle> members = ids.stream().map(id -> find(storeId, id)).toList();
                List<AgentMacroApi.EanDeposit> items = members.stream().map(article -> new AgentMacroApi.EanDeposit(
                        programCode(article.getEan()), article.getDepositCode())).toList();
                UUID userId = members.getFirst().getCreatedBy().getId();
                AgentMacroApi.Job job = group.weighed()
                        ? macros.pluCodes(storeId, new AgentMacroApi.PluCodesRequest(items, group.section(),
                                group.labelFormat(), group.byPiece() ? PIECE_PLU : WEIGHED_PLU, group.shelfLifeDays(),
                                null), group.byPiece(), userId)
                        : macros.deposits(storeId, new AgentMacroApi.DepositsRequest(items, null), userId);
                members.forEach(article -> article.cardQueued(job.id()));
                publish(storeId);
            });
        } catch (ApiException e) {
            ids.forEach(id -> update(storeId, id, article -> article.failed(cardMacro(article) + e.getMessage())));
        }
    }

    /**
     * Oczekujące etykiety i ceny na kasy jednym makrem dla wszystkich gotowych kartotek. Dopóki trwa makro kaucji albo
     * PLU innej kartoteki, ceny czekają i idą po nim.
     */
    private void startPrices(UUID storeId) {
        try {
            transaction.executeWithoutResult(status -> {
                articles.lock("new-article-prices:" + storeId);
                List<NewArticle> ready = articles.findWaitingForPrices(storeId);
                if (ready.isEmpty() || articles.countCardsInMacro(storeId) > 0) {
                    return;
                }
                UUID job = pendingLabels.runForNewArticle(storeId, ready.getFirst().getCreatedBy().getId());
                ready.forEach(article -> article.pricesQueued(job));
                publish(storeId);
            });
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> {
                articles.findWaitingForPrices(storeId)
                        .forEach(article -> article.failed(PRICES_MACRO + e.getMessage()));
                publish(storeId);
            });
        }
    }

    /** Nieudany etap jeszcze raz: plik wczytuje ponownie makro nowych artykułów, dalsze etapy ich własne makra. */
    public NewArticleResponse retry(UUID storeId, UUID id, UUID userId) {
        NewArticle article = transaction.execute(status -> active(storeId, id));
        if (article.getError() == null) {
            throw ApiException.conflict("Ten artykuł nie czeka na ponowienie");
        }
        if (article.getStage() == NewArticleStage.CARD) {
            startCards(storeId, List.of(id));
        } else if (article.getStage() == NewArticleStage.PRICES) {
            update(storeId, id, NewArticle::retried);
            startPrices(storeId);
        } else {
            UUID jobId = articles.findFileStates(List.of(article.getFileItemId())).getFirst().getJobId();
            productFileMacros.retry(storeId, jobId, userId);
            update(storeId, id, NewArticle::retried);
        }
        return get(storeId, id);
    }

    /**
     * „Zrobione ręcznie”: pracownik wczytał plik w Mercalys (dalej idzie makro karty) sam ustawił kaucję lub PLU
     * (dalej idą ceny na kasy) albo sam wysłał ceny.
     * Pliku, który wczyta makro, nie potwierdza się, bo artykuł poszedłby dwa razy.
     */
    public NewArticleResponse confirm(UUID storeId, UUID id, UUID userId) {
        NewArticle article = transaction.execute(status -> active(storeId, id));
        Status current = get(storeId, id).status();
        if (current == Status.DONE) {
            return get(storeId, id);
        }
        if (current != Status.FAILED && current != Status.LOAD_BY_HAND) {
            throw ApiException.conflict("Komputer sklepu jeszcze nad tym pracuje. Poczekaj na koniec makra");
        }
        if (article.getStage() == NewArticleStage.PRICES) {
            update(storeId, id, NewArticle::done);
            return get(storeId, id);
        }
        if (article.getStage() == NewArticleStage.CARD) {
            update(storeId, id, NewArticle::cardReady);
            startPrices(storeId);
            return get(storeId, id);
        }
        // Jak koniec makra nowych artykułów: artykuł z pliku zostaje szkicem do raportu kartoteki.
        transaction.executeWithoutResult(status -> {
            StoreFileQueueItem item = fileItems.findById(article.getFileItemId()).orElseThrow();
            productFiles.exported(storeId, item.getFileName(), item.getContent())
                    .ifPresent(export -> productFiles.confirm(storeId, export, userId));
        });
        loaded(storeId, List.of(id));
        return get(storeId, id);
    }

    /** Anulowanie, dopóki plik nie trafił na komputer sklepu; nieudane zlecenie można zdjąć z listy zawsze. */
    public void cancel(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(status -> {
            NewArticle article = active(storeId, id);
            boolean saved = fileItems.findById(article.getFileItemId()).orElseThrow().getSavedAt() != null;
            Status current = response(article).status();
            if (saved && current != Status.FAILED && current != Status.LOAD_BY_HAND) {
                throw ApiException.conflict(current == Status.DONE ? "Ten artykuł jest już założony"
                        : "Komputer sklepu już zakłada ten artykuł");
            }
            if (!saved) {
                fileQueue.remove(storeId, article.getFileItemId(), userId);
            }
            article.cancel(users.getReferenceById(userId));
            publish(storeId);
        });
    }

    public NewArticleResponse restore(UUID storeId, UUID id) {
        return transaction.execute(status -> {
            NewArticle article = find(storeId, id);
            if (!article.isActive()) {
                if (article.getStage() == NewArticleStage.ARTICLE) {
                    check(storeId, article.getEan(), id);
                }
                if (article.getCalculationId() != null) {
                    calculations.requireNoOrder(storeId, article.getCalculationId());
                }
                article.restore();
                StoreFileQueueItem item = fileItems.findById(article.getFileItemId()).orElseThrow();
                if (item.getRemovedAt() != null) {
                    fileQueue.restore(storeId, item.getId());
                }
                publish(storeId);
            }
            return response(article);
        });
    }

    private NewArticleResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(find(storeId, id)));
    }

    private void update(UUID storeId, UUID id, Consumer<NewArticle> change) {
        transaction.executeWithoutResult(status -> {
            change.accept(find(storeId, id));
            publish(storeId);
        });
    }

    private NewArticle active(UUID storeId, UUID id) {
        NewArticle article = find(storeId, id);
        if (!article.isActive()) {
            throw ApiException.conflict("To zlecenie jest anulowane");
        }
        return article;
    }

    private NewArticle find(UUID storeId, UUID id) {
        return articles.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia nowego artykułu"));
    }

    private void publish(UUID storeId) {
        live.publish(storeId, "new-articles", Map.of());
    }

    private NewArticleResponse response(NewArticle article) {
        return responses(List.of(article)).getFirst();
    }

    private List<NewArticleResponse> responses(List<NewArticle> found) {
        List<UUID> items = found.stream().filter(article -> article.getStage() == NewArticleStage.ARTICLE)
                .map(NewArticle::getFileItemId).filter(Objects::nonNull).toList();
        Map<UUID, FileState> files = items.isEmpty() ? Map.of()
                : articles.findFileStates(items).stream()
                        .collect(Collectors.toMap(FileState::getItemId, Function.identity()));
        return found.stream().map(article -> mapper.toResponse(article, status(article,
                files.get(article.getFileItemId())))).toList();
    }

    private static Status status(NewArticle article, FileState file) {
        if (article.getStage() == NewArticleStage.DONE) {
            return Status.DONE;
        }
        if (article.getError() != null) {
            return Status.FAILED;
        }
        if (article.getStage() == NewArticleStage.CARD) {
            return Status.CARD;
        }
        if (article.getStage() == NewArticleStage.PRICES) {
            return Status.PRICES;
        }
        return file != null && file.getSaved() && !file.getMacroRequested() ? Status.LOAD_BY_HAND : Status.LOADING;
    }
}
