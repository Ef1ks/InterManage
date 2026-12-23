package com.intermanage.backend.salefix.service;

import java.math.BigDecimal;
import java.time.LocalDate;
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
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.plucard.dto.ArticlePlu;
import com.intermanage.backend.plucard.service.PluCodeService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.promotion.dto.PromotionSetupArticle;
import com.intermanage.backend.promotion.service.PromotionSetupService;
import com.intermanage.backend.salefix.component.SaleFixMacro;
import com.intermanage.backend.salefix.dto.SaleFixCreateRequest;
import com.intermanage.backend.salefix.dto.SaleFixDraft;
import com.intermanage.backend.salefix.dto.SaleFixResponse;
import com.intermanage.backend.salefix.entity.SaleFix;
import com.intermanage.backend.salefix.entity.SaleFixLine;
import com.intermanage.backend.salefix.mapper.SaleFixMapper;
import com.intermanage.backend.salefix.repository.SaleFixLineRepository;
import com.intermanage.backend.salefix.repository.SaleFixRepository;
import com.intermanage.backend.sales.service.SalesReportService;

/**
 * Naprawa kart artykułów z asystenta AI („czyta się na sztuki zamiast na kg”). Z kartoteki wynika, jak towar się
 * sprzedaje i co ma być na karcie: Rodzaj sprz. (na wagę tradycyjny, na sztuki samoobsługa), jednostka miary (na
 * wagę kg, na sztuki kg albo L według gramatury z nazwy, a bez niej szt.), Przejście na kasy (na sztuki i w rejonach z kodem PLU 2 = podać cenę, inaczej na wagę 4) i stawka na
 * wypadek VAT-u 0. Makro
 * ({@link SaleFixMacro}) sprawdza kartę w Mercalys i zmienia tylko to, co się nie zgadza.
 */
@Service
public class SaleFixService {

    private static final Logger log = LoggerFactory.getLogger(SaleFixService.class);
    static final String TOPIC = "sale-fixes";
    /** JMSP w kartotece i „Rodzaj sprz.” na karcie: 2 = tradycyjny (towar na wagę), 1 = samoobsługa. */
    private static final Integer WEIGHED_SALE = 2;
    private static final Integer PIECE_SALE = 1;
    /** Jednostka artykułu ważonego, inna niż zwykły kg. */
    private static final String SCALE_UNIT = "A.Wa";
    /** Z ilu artykułów na sztuki makro może odczytać numer tej jednostki. */
    private static final int PIECE_REFERENCES = 3;
    private static final Integer TILL_BLOCKED = (int) Product.TILL_BLOCKED;
    private static final Integer TILL_PRICE = 2;
    /** Spotykane przy warzywach na sztuki: zostaje, ale makro samo go nie wpisuje. */
    private static final Integer TILL_PIECE = 3;
    private static final Integer TILL_SCALE = 4;
    /** Rejony z lady (ryby, mięso, sery, wędliny, drób): waga jest w etykiecie z kodu PLU, więc kasa nigdy nie waży. */
    private static final Set<String> PLU_REGIONS = Set.of("15", "24", "32", "33", "36", "46");
    /** Początek kodu wagi sklepu. */
    private static final String STORE_CODE = "24";
    private static final int UNIT_KG = 2;
    private static final int UNIT_L = 3;
    /** Kody stawek VAT w Mercalys; inne idą bez procentu. */
    private static final Map<Integer, Integer> VAT_PERCENTS = Map.of(1, 23, 2, 8, 6, 5);
    private static final int SALES_DAYS = 180;
    private static final Set<AgentMacroStatus> QUEUED = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED);

    private final SaleFixRepository fixes;
    private final SaleFixLineRepository lines;
    private final PromotionSetupService articles;
    private final ProductRepository products;
    private final ProductCodeRepository codes;
    private final NomenclatureRepository nomenclatures;
    private final SalesReportService sales;
    private final PluCodeService pluCodes;
    private final AgentMacroService macros;
    private final AppUserRepository users;
    private final SaleFixMapper mapper;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public SaleFixService(SaleFixRepository fixes, SaleFixLineRepository lines, PromotionSetupService articles,
            ProductRepository products, ProductCodeRepository codes, NomenclatureRepository nomenclatures, SalesReportService sales,
            PluCodeService pluCodes, AgentMacroService macros, AppUserRepository users, SaleFixMapper mapper,
            LiveEvents live, TransactionTemplate transaction) {
        this.fixes = fixes;
        this.lines = lines;
        this.articles = articles;
        this.products = products;
        this.codes = codes;
        this.nomenclatures = nomenclatures;
        this.sales = sales;
        this.pluCodes = pluCodes;
        this.macros = macros;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
        this.transaction = transaction;
    }

    /**
     * Co ma być na karcie artykułu; nic nie zapisuje. {@code weighed}: jak towar ma się sprzedawać według osoby
     * ({@code null} = według kartoteki), {@code vatPercent}: stawka od osoby, {@code unblock}: potwierdzone zdjęcie
     * blokady, {@code tillScale}: towar z kodem 24 waży kasjer (nie działa w rejonach
     * z kodem PLU).
     */
    public SaleFixDraft draft(UUID storeId, String code, Boolean weighed, Integer vatPercent, boolean unblock,
            boolean tillScale) {
        Product product = product(storeId, code);
        boolean inCatalog = weighed(storeId, product);
        boolean byWeight = weighed == null ? inCatalog : weighed;
        // Etykieta z kodem 24 ma już wagę z lady, więc kasa nie waży (w kartotece prawie zawsze przejście 2).
        String scale = byWeight ? pluCodes.scaleCode(storeId, product) : null;
        Measure measure = measure(product, byWeight);
        Integer vat = vatCode(storeId, product, vatPercent);
        List<Integer> allowed = !byWeight ? List.of(TILL_PRICE, TILL_PIECE)
                : pluRegion(product) ? List.of(TILL_PRICE) : scale != null && !tillScale ? List.of(TILL_PRICE, TILL_SCALE) : List.of(TILL_SCALE);
        return new SaleFixDraft(product.getItm8(), product.getEan(), product.getName(), product.getBrand(), byWeight,
                product.getUnit(), measure == null ? null : measure.unit(),
                measure == null ? null : measure.netContent(), integer(product.getTillCode()), allowed.getFirst(),
                allowed, integer(product.getVatCode()), vat, vat == null ? null : VAT_PERCENTS.get(vat), scale,
                unblock || sold(storeId, product), tillScale, doubt(product, byWeight, inCatalog),
                integer(product.getSaleUnitCode()), byWeight ? WEIGHED_SALE : PIECE_SALE,
                byWeight && pluRegion(product) && pluMissing(storeId, product, scale));
    }

    /**
     * Zablokowanie sprzedaży artykułu: Przejście na kasy 1, reszta karty zostaje. {@code doubt} mówi, że towar jest na
     * stanie albo się sprzedaje.
     */
    public SaleFixDraft block(UUID storeId, String code) {
        Product product = product(storeId, code);
        List<String> signs = new ArrayList<>();
        if (product.getStock() != null && product.getStock().signum() > 0) {
            signs.add("ma stan " + product.getStock().stripTrailingZeros().toPlainString().replace('.', ','));
        }
        if (sold(storeId, product)) {
            signs.add("sprzedawał się w ostatnich " + SALES_DAYS + " dniach");
        }
        return new SaleFixDraft(product.getItm8(), product.getEan(), product.getName(), product.getBrand(),
                weighed(storeId, product), product.getUnit(), null, null, integer(product.getTillCode()), TILL_BLOCKED,
                List.of(TILL_BLOCKED), integer(product.getVatCode()), null, null, null, true, false,
                signs.isEmpty() ? null : "Według kartoteki " + String.join(" i ", signs),
                integer(product.getSaleUnitCode()), null, false);
    }

    /** Propozycja zablokowania, a nie naprawy karty. */
    public static boolean blocks(SaleFixDraft draft) {
        return draft.tillCode() == TILL_BLOCKED;
    }

    /**
     * Towar z lady musi mieć kod 24 w multikodach i kod PLU. Pusty PLU w raporcie jest pewny tylko, gdy kod 24 jest
     * priorytetowy; założenie w trakcie to nie brak.
     */
    private boolean pluMissing(UUID storeId, Product product, String scale) {
        ArticlePlu plu = pluCodes.article(storeId, product);
        String state = plu == null ? "NONE" : plu.state();
        if (scale == null) {
            return Set.of("NONE", "UNKNOWN", "FAILED", "CANCELLED").contains(state)
                    || state.equals("DONE") && !product.getEan().startsWith(STORE_CODE);
        }
        return state.equals("NONE") && product.getEan().startsWith(STORE_CODE);
    }

    private static boolean pluRegion(Product product) {
        return product.getRegionCode() != null && PLU_REGIONS.contains(product.getRegionCode());
    }

    /**
     * Na wagę według kartoteki: waga na kasie albo typ sprzedaży 2 w kg, o ile to nie paczka z gramaturą. Towar z lady
     * z kodem 24 jest na wagę także wtedy, gdy ma zły rodzaj sprzedaży.
     */
    private boolean weighed(UUID storeId, Product product) {
        Integer till = integer(product.getTillCode());
        if (TILL_SCALE.equals(till)) {
            return true;
        }
        if (pluRegion(product) && !packed(product) && pluCodes.scaleCode(storeId, product) != null) {
            return true;
        }
        return !TILL_PIECE.equals(till) && WEIGHED_SALE.equals(integer(product.getSaleUnitCode()))
                && Measure.KG.equals(Measure.normalizeUnit(product.getUnit())) && !packed(product);
    }

    /** Paczka z gramaturą poniżej 1 kg i taką samą wagą w kartotece sprzedaje się na sztuki. */
    private static boolean packed(Product product) {
        Measure named = Measure.parse(product.getName());
        BigDecimal content = product.getNetContent();
        return named != null && named.netContent().compareTo(BigDecimal.ONE) < 0 && content != null
                && content.compareTo(named.netContent()) == 0;
    }

    /** Jednostka do sprawdzenia na karcie; {@code null} = zostaje, jaka jest. */
    private static Measure measure(Product product, boolean weighed) {
        String current = Measure.normalizeUnit(product.getUnit());
        if (weighed) {
            return new Measure(Measure.L.equals(current) ? Measure.L : Measure.KG, BigDecimal.ONE, 1);
        }
        Measure named = Measure.parse(product.getName());
        // Waga 1 to zapis towaru ważonego albo brak danych; inna zostaje, bo jest z opakowania.
        boolean noWeight = product.getNetContent() == null || product.getNetContent().compareTo(BigDecimal.ONE) == 0;
        if (named == null) {
            return Measure.KG.equals(current) && noWeight ? Measure.piece() : null;
        }
        boolean good = named.unit().equals(current) && !SCALE_UNIT.equalsIgnoreCase(product.getUnit().strip())
                && (!noWeight || named.netContent().compareTo(BigDecimal.ONE) == 0);
        return good ? null : named;
    }

    private static String doubt(Product product, boolean weighed, boolean inCatalog) {
        if (weighed == inCatalog) {
            return null;
        }
        if (!weighed) {
            return "W kartotece to towar na wagę";
        }
        return "W kartotece to towar na sztuki" + (Measure.parse(product.getName()) == null ? ""
                : " z gramaturą w nazwie") + ". Ustaw na wagę tylko, jeśli naprawdę się go waży";
    }

    /** Stawka od osoby, z kartoteki, a gdy tam jest 0, z nomenklatury sklepu; {@code null} = nieznana. */
    private Integer vatCode(UUID storeId, Product product, Integer percent) {
        if (percent != null) {
            return VAT_PERCENTS.entrySet().stream().filter(entry -> entry.getValue().equals(percent))
                    .map(Map.Entry::getKey).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Stawka VAT może być 5, 8 albo 23%"));
        }
        if (product.getVatCode() != null && product.getVatCode() > 0) {
            return integer(product.getVatCode());
        }
        return product.getSubfamilyCode() == null ? null
                : nomenclatures.findByStoreIdAndCodeIn(storeId, List.of(product.getSubfamilyCode())).stream()
                        .map(Nomenclature::getVatCode).filter(code -> code != null && code > 0).findFirst()
                        .map(SaleFixService::integer).orElse(null);
    }

    /** Towar z rotacją i sprzedażą z ostatnich miesięcy: blokada na kasie to pomyłka. */
    private boolean sold(UUID storeId, Product product) {
        if (product.getRotation() == null || product.getRotation().signum() <= 0) {
            return false;
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        return sales.history(storeId, today.minusDays(SALES_DAYS), today, product.getItm8(), null, false, null)
                .total().quantity().signum() > 0;
    }

    /** „Tak, popraw”: wszystkie artykuły w jednym makrze. Makro, które nie ruszy, zostawia powód i „Ponów”. */
    public SaleFixResponse create(UUID storeId, SaleFixCreateRequest body, UUID userId) {
        UUID id = transaction.execute(status -> {
            lock(storeId);
            List<UUID> proposals = body.items().stream().map(SaleFixCreateRequest.Item::proposalId)
                    .filter(Objects::nonNull).toList();
            if (forProposals(storeId, proposals).values().stream()
                    .anyMatch(fix -> !fix.status().equals("CANCELLED"))) {
                throw ApiException.conflict("Ta naprawa jest już zlecona");
            }
            SaleFix fix = fixes.saveAndFlush(new SaleFix(storeId, users.getReferenceById(userId)));
            Set<String> seen = new HashSet<>();
            int position = 0;
            for (SaleFixCreateRequest.Item item : body.items()) {
                SaleFixDraft draft = Boolean.TRUE.equals(item.block()) ? block(storeId, item.code())
                        : draft(storeId, item.code(), item.weighed(), item.vatPercent(),
                                Boolean.TRUE.equals(item.unblock()), Boolean.TRUE.equals(item.tillScale()));
                if (!seen.add(draft.itm8())) {
                    throw ApiException.badRequest("Artykuł " + draft.name() + " jest na liście dwa razy");
                }
                if (blocked(draft)) {
                    throw ApiException.conflict("Artykuł " + draft.name() + " jest zablokowany na kasach i nie ma "
                            + "sprzedaży. Potwierdź asystentowi, że ma wrócić do sprzedaży");
                }
                lines.save(new SaleFixLine(fix.getId(), ++position, item.proposalId(), draft,
                        unitCode(draft.unit())));
            }
            return fix.getId();
        });
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private static Integer unitCode(String unit) {
        return switch (unit) {
            case null -> null;
            case Measure.L -> UNIT_L;
            case Measure.PIECE -> SaleFixMacro.PIECE_UNIT;
            default -> UNIT_KG;
        };
    }

    /** Zablokowany na kasach bez sprzedaży: odblokowuje go tylko osoba, która to potwierdzi. */
    public static boolean blocked(SaleFixDraft draft) {
        return TILL_BLOCKED.equals(draft.currentTillCode()) && !draft.unblock();
    }

    private void send(UUID storeId, UUID id, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> start(storeId, id, userId));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, id).failed(e.getMessage()));
        } catch (RuntimeException e) {
            log.warn("Makro naprawy kart {}", id, e);
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Nie udało się zlecić makra"));
        }
    }

    private void start(UUID storeId, UUID id, UUID userId) {
        lock(storeId);
        SaleFix fix = load(storeId, id);
        AgentMacroApi.Job previous = job(fix);
        if (previous != null && previous.finishedAt() == null) {
            return;
        }
        List<SaleFixLine> found = lines.findBySaleFixIdOrderByPosition(id);
        Map<String, List<ProductCode>> byArticle = codes
                .findCurrentByItm8s(storeId, byItm8(found)).stream()
                .collect(Collectors.groupingBy(ProductCode::getItm8));
        List<SaleFixMacro.Item> items = found.stream()
                .map(line -> mapper.toItem(line, unitCodes(line, byArticle.getOrDefault(line.getItm8(), List.of()))))
                .toList();
        List<SaleFixMacro.Piece> pieces = items.stream().allMatch(item -> item.weighed() || item.blocks())
                ? List.of()
                : codes.findSoldByPiece(storeId, byItm8(found), Limit.of(PIECE_REFERENCES)).stream()
                        .map(code -> new SaleFixMacro.Piece(code.getItm8(), code.getEan())).toList();
        boolean blocks = items.stream().allMatch(SaleFixMacro.Item::blocks);
        String title = items.size() == 1
                ? (blocks ? "Zablokowanie artykułu: " : "Naprawa karty: ") + items.getFirst().name()
                : (blocks ? "Zablokowanie artykułów (" : "Naprawa kart artykułów (") + items.size() + ")";
        fix.sent(macros.saleFix(storeId, title, SaleFixMacro.build(items, pieces), items.size(), userId).id());
        fixes.flush();
    }

    private static List<String> byItm8(List<SaleFixLine> found) {
        return found.stream().map(SaleFixLine::getItm8).toList();
    }

    /**
     * Kody, których jednostkę sprzedaży makro sprawdza w multikodach. Towar na sztuki: wszystkie. Na wagę bez kodów
     * producenta z innym opakowaniem niż 1: to gotowa paczka o stałej wadze, a nie towar ważony.
     */
    private static List<String> unitCodes(SaleFixLine line, List<ProductCode> found) {
        return Stream.concat(Stream.of(line.getEan()), found.stream()
                .filter(code -> !line.isWeighed() || code.getEan().startsWith("2") || code.getSalePack() == null
                        || code.getSalePack().compareTo(BigDecimal.ONE) == 0)
                .map(ProductCode::getEan).sorted()).distinct().toList();
    }

    /** „Ponów”: całe makro od nowa, bo karty już poprawione tylko sprawdza. */
    public SaleFixResponse retry(UUID storeId, UUID id, UUID userId) {
        String status = get(storeId, id).status();
        if (!status.equals("FAILED") && !status.equals("PARTIAL")) {
            throw ApiException.conflict("To zlecenie nie czeka na ponowienie");
        }
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Spróbuj ponownie” w panelu aktywności komputera. */
    public AgentMacroApi.Job retryMacro(UUID storeId, UUID jobId, UUID userId) {
        UUID id = fixes.findByMacroJobId(jobId).filter(fix -> fix.getStoreId().equals(storeId)).map(SaleFix::getId)
                .orElseThrow(() -> ApiException.notFound("To makro nie poprawiało kart z asystenta"));
        SaleFixResponse retried = retry(storeId, id, userId);
        if (retried.status().equals("FAILED")) {
            throw ApiException.conflict(retried.failure());
        }
        return macros.get(storeId, transaction.execute(status -> load(storeId, id).getMacroJobId()));
    }

    /** Anulowanie (znacznik) zlecenia, którego makro jeszcze nie ruszyło albo się nie udało. */
    public SaleFixResponse cancel(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(transactionStatus -> {
            SaleFix fix = load(storeId, id);
            switch (response(fix).status()) {
                case "CANCELLED" -> {
                    return;
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je "
                        + "można tylko tam (Esc).");
                case "DONE", "PARTIAL" -> throw ApiException.conflict("Karty są już sprawdzone w Mercalys");
                case "WAITING" -> macros.cancel(storeId, fix.getMacroJobId(), userId);
                default -> {
                }
            }
            fix.cancel(users.getReferenceById(userId));
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Przywróć”: zlecenie wraca jako nieudane i czeka na „Ponów”. */
    public SaleFixResponse restore(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(status -> {
            SaleFix fix = load(storeId, id);
            if (fix.getCancelledAt() != null) {
                fix.restore();
                fix.failed("Zlecenie przywrócone: kliknij „Ponów”");
            }
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private SaleFixResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(load(storeId, id)));
    }

    /** Najnowsze zlecenie każdej z propozycji asystenta. */
    public Map<UUID, SaleFixResponse> forProposals(UUID storeId, Collection<UUID> proposalIds) {
        if (proposalIds.isEmpty()) {
            return Map.of();
        }
        return transaction.execute(status -> {
            Map<UUID, UUID> byProposal = new LinkedHashMap<>();
            for (SaleFixLine line : lines.findByProposals(storeId, proposalIds)) {
                byProposal.putIfAbsent(line.getProposalId(), line.getSaleFixId());
            }
            Map<UUID, SaleFixResponse> responses = fixes.findAllById(Set.copyOf(byProposal.values())).stream()
                    .collect(Collectors.toMap(SaleFix::getId, this::response));
            Map<UUID, SaleFixResponse> result = new LinkedHashMap<>();
            byProposal.forEach((proposal, fix) -> result.put(proposal, responses.get(fix)));
            return result;
        });
    }

    private SaleFixResponse response(SaleFix fix) {
        AgentMacroApi.Job job = job(fix);
        List<SaleFixLine> found = lines.findBySaleFixIdOrderByPosition(fix.getId());
        Map<String, SaleFixMacro.Outcome> outcomes = SaleFixMacro.outcomes(job == null ? null : job.message());
        List<SaleFixResponse.Result> results = found.stream()
                .filter(line -> outcomes.containsKey(SaleFixMacro.key(line.getItm8())))
                .map(line -> mapper.toResult(line.getItm8(), outcomes.get(SaleFixMacro.key(line.getItm8())))).toList();
        String status = status(fix, job);
        if (status.equals("DONE") && (results.size() < found.size()
                || results.stream().anyMatch(result -> !result.problems().isEmpty()))) {
            status = "PARTIAL";
        }
        String failure = null;
        if (status.equals("FAILED")) {
            failure = fix.getFailure() != null ? fix.getFailure()
                    : job != null && job.message() != null && !job.message().isBlank() ? job.message()
                            : "Makro nie skończyło (protokół w Agencie sklepu)";
        }
        return mapper.toResponse(fix, status, failure, found.size(), results, job);
    }

    private static String status(SaleFix fix, AgentMacroApi.Job job) {
        if (fix.getCancelledAt() != null) {
            return "CANCELLED";
        }
        if (fix.getFailure() != null) {
            return "FAILED";
        }
        if (job == null) {
            return "WAITING";
        }
        AgentMacroStatus status = AgentMacroStatus.valueOf(job.status());
        if (QUEUED.contains(status)) {
            return "WAITING";
        }
        if (status == AgentMacroStatus.RUNNING) {
            return "RUNNING";
        }
        return status == AgentMacroStatus.DONE ? "DONE" : "FAILED";
    }

    private AgentMacroApi.Job job(SaleFix fix) {
        return fix.getMacroJobId() == null ? null : macros.peek(fix.getStoreId(), fix.getMacroJobId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() == AgentMacroKind.SALE_FIX) {
            live.publish(event.storeId(), TOPIC, Map.of());
        }
    }

    /** Naprawy sklepu po kolei: ta sama propozycja nie pójdzie do dwóch makr. */
    private void lock(UUID storeId) {
        products.lockForImport("sale-fix:" + storeId);
    }

    private SaleFix load(UUID storeId, UUID id) {
        return fixes.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia naprawy kart"));
    }

    /** Artykuł po ITM8 albo dowolnym jego EAN-ie (jak przy promocjach); krótki ITM8 ma pierwszeństwo. */
    private Product product(UUID storeId, String code) {
        String digits = SaleFixMacro.key(code);
        List<PromotionSetupArticle> found = digits.isEmpty() ? List.of()
                : articles.articles(storeId, List.of(digits)).stream()
                        .filter(article -> article.itm8() != null && !article.draft()).toList();
        Product product = found.stream().filter(one -> SaleFixMacro.key(one.itm8()).equals(digits)).findFirst()
                .or(() -> found.stream().findFirst())
                .flatMap(one -> products.findByStoreIdAndItm8(storeId, one.itm8()))
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu z kodem " + code));
        if (product.getEan() == null || product.getEan().isBlank()) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma w kartotece EAN-u");
        }
        return product;
    }

    private static Integer integer(Short value) {
        return value == null ? null : value.intValue();
    }
}
