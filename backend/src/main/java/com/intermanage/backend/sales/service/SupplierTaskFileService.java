package com.intermanage.backend.sales.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.MonthlySupplierPurchase;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.sales.component.SupplierTaskCsv;
import com.intermanage.backend.sales.dto.SupplierTaskAnswerRequest;
import com.intermanage.backend.sales.dto.SupplierTaskAnswerResponse;
import com.intermanage.backend.sales.dto.SupplierTaskFilesResult;
import com.intermanage.backend.sales.dto.SupplierTaskFilesResult.Excluded;
import com.intermanage.backend.sales.dto.SupplierTaskFilesResult.Question;
import com.intermanage.backend.sales.dto.SupplierTaskFilesResult.Target;
import com.intermanage.backend.sales.entity.SupplierTask;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.supplier.service.SupplierNipChangeService;

/**
 * Pliki zakupów dostawców z listy zadań ({@link SupplierTaskService}): jeden plik na numer dostawcy, wiersz na zadanie,
 * kwoty netto po miesiącach. Zakup liczymy jak w {@link TurnoverFileService}: przyjęcia i korekty z datą w miesiącu,
 * korekta obniża miesiąc, w którym ją wystawiono. Trwający miesiąc zostaje pusty.
 * <p>
 * Zakup w rejonie z listy idzie do jego zadania. Rejon spoza listy nie ginie: pytamy, do którego zadania go doliczyć.
 * Pytamy też o rodziny rejonu, który ten sam NIP ma pod kilkoma numerami albo zadaniami (np. INDEKS szkolna i baterie).
 */
@Service
public class SupplierTaskFileService {

    private static final int MONTHS = 12;

    private final SupplierTaskService supplierTasks;
    private final DocumentLineRepository lines;
    private final SupplierRepository suppliers;
    private final SupplierNipChangeService nipChanges;
    private final NomenclatureRepository nomenclatures;
    private final StoreRepository stores;

    public SupplierTaskFileService(SupplierTaskService supplierTasks, DocumentLineRepository lines,
            SupplierRepository suppliers, SupplierNipChangeService nipChanges, NomenclatureRepository nomenclatures,
            StoreRepository stores) {
        this.supplierTasks = supplierTasks;
        this.lines = lines;
        this.suppliers = suppliers;
        this.nipChanges = nipChanges;
        this.nomenclatures = nomenclatures;
        this.stores = stores;
    }

    /** {@code month} puste = wszystkie zakończone miesiące roku. */
    @Transactional(readOnly = true)
    public SupplierTaskFilesResult files(UUID storeId, int year, Integer month,
            List<SupplierTaskAnswerRequest> given) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        YearMonth current = YearMonth.now(StoreTime.ZONE);
        YearMonth first = YearMonth.of(year, month == null ? 1 : month);
        YearMonth last = YearMonth.of(year, month == null ? MONTHS : month);
        if (!first.isBefore(current)) {
            throw ApiException.badRequest(month == null ? "W tym roku nie skończył się jeszcze żaden miesiąc"
                    : "Ten miesiąc jeszcze się nie skończył");
        }
        LocalDate end = (last.isBefore(current) ? last.plusMonths(1) : current).atDay(1);

        List<SupplierTask> tasks = supplierTasks.currentTasks();
        if (tasks.isEmpty()) {
            throw ApiException.conflict("Nie ma jeszcze listy zadań dostawców. Wgrywa ją właściciel w Ustawieniach.");
        }
        Map<String, List<SupplierTask>> byNip = new LinkedHashMap<>();
        tasks.forEach(task -> byNip.computeIfAbsent(task.getNip(), nip -> new ArrayList<>()).add(task));

        Map<String, Map<String, BigDecimal[]>> bought = purchases(storeId, byNip, first.atDay(1), end);
        Map<String, String> codeNames = codeNames(storeId, bought);
        Map<String, Target> answers = answers(given);

        Map<Target, BigDecimal[]> amounts = new HashMap<>();
        List<Question> questions = new ArrayList<>();
        List<Excluded> excluded = new ArrayList<>();
        byNip.forEach((nip, ofSupplier) -> {
            List<Target> targets = targets(ofSupplier);
            String name = ofSupplier.getFirst().getSupplierName();
            new TreeMap<>(bought.getOrDefault(nip, Map.of())).forEach((code, months) -> {
                // Nomenklatura wyzerowana korektami w każdym miesiącu nie wymaga decyzji.
                if (Arrays.stream(months).allMatch(value -> rounded(value) == null)) {
                    return;
                }
                List<Target> ofRegion = targetsOfRegion(ofSupplier, code);
                Target target;
                if (ofRegion.size() == 1) {
                    target = ofRegion.getFirst();
                } else {
                    String key = nip + "|" + code;
                    Target answer = answers.get(key);
                    // Zadanie z odpowiedzi mogło zniknąć z nowszej listy: wtedy pytamy ponownie.
                    if (!answers.containsKey(key) || answer != null && !targets.contains(answer)) {
                        questions.add(new Question(nip, name, code, codeNames.get(code), sum(months), targets,
                                targets.size() == 1 ? targets.getFirst() : null));
                        return;
                    }
                    if (answer == null) {
                        excluded.add(new Excluded(name, code, codeNames.get(code), sum(months)));
                        return;
                    }
                    target = answer;
                }
                BigDecimal[] sums = amounts.computeIfAbsent(target, ignored -> zeros());
                for (int i = 0; i < MONTHS; i++) {
                    sums[i] = sums[i].add(months[i]);
                }
            });
        });
        if (!questions.isEmpty()) {
            return new SupplierTaskFilesResult(year, month, List.of(), BigDecimal.ZERO, null, null, questions, excluded);
        }

        String suffix = "_" + (month == null ? String.valueOf(year) : first.toString()) + ".csv";
        List<SupplierTaskFilesResult.File> files = new ArrayList<>();
        Map<String, List<SupplierTask>> byNumber = new LinkedHashMap<>();
        tasks.forEach(task -> byNumber.computeIfAbsent(task.getSupplierNumber(), key -> new ArrayList<>()).add(task));
        byNumber.forEach((number, ofNumber) -> {
            List<SupplierTaskFilesResult.Row> rows = new ArrayList<>();
            for (Target target : targets(ofNumber)) {
                BigDecimal[] months = amounts.get(target);
                if (months == null) {
                    continue;
                }
                List<BigDecimal> cells = Arrays.stream(months).map(SupplierTaskFileService::rounded).toList();
                if (cells.stream().anyMatch(Objects::nonNull)) {
                    rows.add(new SupplierTaskFilesResult.Row(target.taskName(), cells, sum(months)));
                }
            }
            if (!rows.isEmpty()) {
                byte[] csv = SupplierTaskCsv.write(number, year, store.getNumber(), rows.stream()
                        .map(row -> new SupplierTaskCsv.Row(row.taskName(), row.months())).toList());
                files.add(new SupplierTaskFilesResult.File(number, ofNumber.getFirst().getSupplierName(),
                        number + suffix, base64(csv), rows, total(rows.stream().map(SupplierTaskFilesResult.Row::total)
                                .toList())));
            }
        });
        String archiveName = "dostawcy_" + store.getNumber() + suffix.replace(".csv", ".zip");
        return new SupplierTaskFilesResult(year, month, files,
                total(files.stream().map(SupplierTaskFilesResult.File::total).toList()), archiveName,
                files.isEmpty() ? null : base64(zip(files)), List.of(), excluded);
    }

    /** NIP z listy -> kod (rejon albo rodzina, patrz {@link #code}) -> zakup w 12 miesiącach. */
    private Map<String, Map<String, BigDecimal[]>> purchases(UUID storeId, Map<String, List<SupplierTask>> byNip,
            LocalDate from, LocalDate to) {
        Map<String, Set<String>> linked = nipChanges.linkedNips(storeId);
        Map<String, String> nipByCode = new HashMap<>();
        for (Supplier supplier : suppliers.findImported(storeId)) {
            String nip = supplier.getNip() == null ? "" : supplier.getNip().replaceAll("\\D", "");
            // NIP bazy ITM stoi na liście przy innym dostawcy (KACZKA): refaktury bazy to nie jego zakup.
            if (nip.length() != 10 || TurnoverFileService.NOT_SUPPLIERS.contains(nip)) {
                continue;
            }
            if (!byNip.containsKey(nip)) {
                nip = linked.getOrDefault(nip, Set.of()).stream().filter(byNip::containsKey).sorted().findFirst()
                        .orElse(null);
            }
            if (nip != null) {
                nipByCode.put(supplier.getCode(), nip);
            }
        }
        Map<String, Map<String, BigDecimal[]>> bought = new HashMap<>();
        for (MonthlySupplierPurchase row : lines.sumMonthlyPurchaseBySupplierAndNomenclature(storeId,
                TurnoverFileService.TYPES, from.atStartOfDay(), to.atStartOfDay())) {
            String nip = nipByCode.get(row.getSupplierCode());
            if (nip != null) {
                BigDecimal[] months = bought.computeIfAbsent(nip, key -> new HashMap<>())
                        .computeIfAbsent(code(byNip.get(nip), row.getNomenclatureCode()), key -> zeros());
                months[row.getMonth() - 1] = months[row.getMonth() - 1].add(row.getPurchaseValue());
            }
        }
        return bought;
    }

    /** Rejon linii, a gdy dostawca ma w nim kilka zadań do wyboru, jej rodzina; {@code ""} bez nomenklatury. */
    private static String code(List<SupplierTask> ofSupplier, String nomenclature) {
        String digits = nomenclature == null ? "" : nomenclature.replaceAll("\\s", "");
        if (digits.length() < 2) {
            return "";
        }
        return targetsOfRegion(ofSupplier, digits).size() > 1 && digits.length() >= 4 ? digits.substring(0, 4)
                : digits.substring(0, 2);
    }

    private static List<Target> targetsOfRegion(List<SupplierTask> ofSupplier, String code) {
        return code.length() < 2 ? List.of()
                : targets(ofSupplier.stream().filter(task -> task.getRegionCode().equals(code.substring(0, 2))).toList());
    }

    private static List<Target> targets(List<SupplierTask> tasks) {
        return tasks.stream().map(task -> new Target(task.getSupplierNumber(), task.getTaskName())).distinct().toList();
    }

    /** {@code NIP|kod} -> zadanie albo {@code null} = nie liczyć; odpowiedzi z okna przed zapamiętanymi. */
    private Map<String, Target> answers(List<SupplierTaskAnswerRequest> given) {
        Map<String, Target> answers = new HashMap<>();
        for (SupplierTaskAnswerResponse saved : supplierTasks.answers()) {
            answers.put(saved.nip() + "|" + saved.code(), target(saved.supplierNumber(), saved.taskName()));
        }
        for (SupplierTaskAnswerRequest answer : given == null ? List.<SupplierTaskAnswerRequest>of() : given) {
            answers.put(answer.nip() + "|" + answer.code(), target(answer.supplierNumber(), answer.taskName()));
        }
        return answers;
    }

    private static Target target(String supplierNumber, String taskName) {
        return taskName == null ? null : new Target(supplierNumber, taskName);
    }

    private Map<String, String> codeNames(UUID storeId, Map<String, Map<String, BigDecimal[]>> bought) {
        Set<String> codes = new HashSet<>();
        bought.values().forEach(ofSupplier -> codes.addAll(ofSupplier.keySet()));
        Map<String, String> names = new HashMap<>();
        nomenclatures.findByStoreIdAndCodeIn(storeId, codes)
                .forEach(nomenclature -> names.put(nomenclature.getCode(), nomenclature.getName()));
        return names;
    }

    private static BigDecimal[] zeros() {
        BigDecimal[] months = new BigDecimal[MONTHS];
        Arrays.fill(months, BigDecimal.ZERO);
        return months;
    }

    /** Kwota do grosza albo {@code null}, gdy wychodzi zero (pusta komórka). */
    private static BigDecimal rounded(BigDecimal value) {
        BigDecimal rounded = value.setScale(2, RoundingMode.HALF_UP);
        return rounded.signum() == 0 ? null : rounded;
    }

    /** Suma miesięcy zaokrąglonych jak w pliku. */
    private static BigDecimal sum(BigDecimal[] months) {
        return total(Arrays.stream(months).map(SupplierTaskFileService::rounded).filter(Objects::nonNull).toList());
    }

    private static BigDecimal total(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] zip(List<SupplierTaskFilesResult.File> files) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (SupplierTaskFilesResult.File file : files) {
                zip.putNextEntry(new ZipEntry(file.fileName()));
                zip.write(Base64.getDecoder().decode(file.content()));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
