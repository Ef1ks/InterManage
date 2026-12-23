package com.intermanage.backend.produceorder.service;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.PdfPages;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.produceorder.component.ProduceLeafletModel;
import com.intermanage.backend.produceorder.dto.ProduceLeaflets;
import com.intermanage.backend.produceorder.entity.ProduceKind;
import com.intermanage.backend.produceorder.entity.ProduceKindName;
import com.intermanage.backend.produceorder.entity.ProduceLeafletForm;
import com.intermanage.backend.produceorder.entity.ProduceLeafletLine;
import com.intermanage.backend.produceorder.mapper.ProduceLeafletMapper;
import com.intermanage.backend.produceorder.repository.ProduceKindNameRepository;
import com.intermanage.backend.produceorder.repository.ProduceKindRepository;
import com.intermanage.backend.produceorder.repository.ProduceLeafletFormRepository;
import com.intermanage.backend.produceorder.repository.ProduceLeafletLineRepository;

/**
 * Zapowiedzi gazetki warzyw i stała oferta z formularzy zamówień IMC (SOWA na portalu Grupy Muszkieterów): agent sklepu
 * pobiera listę i PDF-y ({@code PortalService}), model czyta z PDF-a artykuły i łączy je po nazwie z rodzajem kalendarza
 * i z naszymi artykułami, bo kody w formularzu są dopiero przyszłe. Propozycja zamówienia liczy ich dni jak promocję.
 */
@Service
public class ProduceLeafletService {

    /** Formularz z listy IMC; {@code sourceKey} rozpoznaje także zmianę tytułu. */
    public record Listed(String sourceKey, int number, String title, boolean promotional, LocalDate validFrom,
            LocalDate validTo, LocalDateTime orderUntil, List<LocalDate> dispatches) {
    }

    /** Zapowiedź korekty ceny w tekście PDF-a, który gubi część polskich liter. */
    private static final Pattern CORRECTION = Pattern.compile("skoryg|korekt|korygow", Pattern.CASE_INSENSITIVE);

    private record Prepared(boolean read, boolean needsCorrections, String title, List<ProduceKind> kinds,
            Map<UUID, List<ProduceKindName>> names) {
    }

    private final ProduceLeafletFormRepository forms;
    private final ProduceLeafletLineRepository lines;
    private final ProduceKindRepository kinds;
    private final ProduceKindNameRepository names;
    private final AppUserRepository users;
    private final ProduceLeafletModel model;
    private final ProduceLeafletMapper mapper;
    private final TransactionTemplate transaction;

    public ProduceLeafletService(ProduceLeafletFormRepository forms, ProduceLeafletLineRepository lines,
            ProduceKindRepository kinds, ProduceKindNameRepository names, AppUserRepository users,
            ProduceLeafletModel model, ProduceLeafletMapper mapper, TransactionTemplate transaction) {
        this.forms = forms;
        this.lines = lines;
        this.kinds = kinds;
        this.names = names;
        this.users = users;
        this.model = model;
        this.mapper = mapper;
        this.transaction = transaction;
    }

    /** Zapisuje formularze widziane na liście i zwraca klucze tych, których PDF-a jeszcze nie odczytaliśmy. */
    @Transactional
    public Set<String> remember(List<Listed> listed) {
        Map<String, ProduceLeafletForm> known = forms.findBySourceKeyIn(listed.stream().map(Listed::sourceKey).toList())
                .stream().collect(Collectors.toMap(ProduceLeafletForm::getSourceKey, form -> form));
        Set<String> keys = listed.stream().map(Listed::sourceKey).collect(Collectors.toSet());
        forms.findByPortalNumberInAndReplacedAtIsNull(listed.stream().map(Listed::number).toList()).stream()
                .filter(older -> !keys.contains(older.getSourceKey())).forEach(ProduceLeafletForm::replace);
        for (Listed item : listed) {
            ProduceLeafletForm form = known.computeIfAbsent(item.sourceKey(), key -> new ProduceLeafletForm(key,
                    item.number(), item.title(), item.promotional(), item.validFrom(), item.validTo()));
            form.seen(item.orderUntil(), item.dispatches());
            forms.save(form);
        }
        return known.values().stream().filter(form -> form.getReadAt() == null).map(ProduceLeafletForm::getSourceKey)
                .collect(Collectors.toSet());
    }

    /** Formularze odczytane, zanim odczyt znał korekty ceny bazowej. */
    @Transactional(readOnly = true)
    public Set<String> needingCorrections(Collection<String> sourceKeys) {
        return forms.findBySourceKeyIn(sourceKeys).stream().filter(ProduceLeafletForm::needsCorrections)
                .map(ProduceLeafletForm::getSourceKey).collect(Collectors.toSet());
    }

    /**
     * Odczyt pobranego PDF-a; model pracuje poza transakcją. Błąd zostaje przy pliku, a następne sprawdzenie portalu
     * próbuje znowu.
     */
    public void importPdf(String sourceKey, byte[] pdf) {
        Prepared prepared = transaction.execute(status -> {
            ProduceLeafletForm form = forms.findBySourceKey(sourceKey)
                    .orElseThrow(() -> ApiException.notFound("Nie ma formularza IMC tego pliku"));
            Map<UUID, List<ProduceKindName>> byKind = names.findAllWithKind().stream()
                    .filter(name -> name.getKind() != null && name.getKind().getDeletedAt() == null)
                    .collect(Collectors.groupingBy(name -> name.getKind().getId()));
            return new Prepared(form.getReadAt() != null, form.needsCorrections(), form.getTitle(), kinds.findActive(),
                    byKind);
        });
        if (prepared.read() && !prepared.needsCorrections()) {
            return;
        }
        if (prepared.kinds().isEmpty()) {
            throw ApiException.conflict("Najpierw zbuduj kalendarz sezonowości, bo artykuły łączymy z jego rodzajami");
        }
        if (!model.available()) {
            throw ApiException.conflict("Serwer nie ma klucza do modelu AI");
        }
        String text;
        try {
            text = PdfPages.text(pdf);
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać PDF-a formularza IMC");
        }
        if (text.isBlank()) {
            throw ApiException.badRequest("PDF formularza IMC nie ma tekstu");
        }
        if (prepared.read() && !CORRECTION.matcher(text).find()) {
            transaction.executeWithoutResult(
                    status -> forms.findBySourceKey(sourceKey).orElseThrow().correctionsChecked());
            return;
        }
        List<ProduceLeafletModel.Item> items = model.read(prepared.title(), text,
                prepared.kinds().stream().map(ProduceKind::getName).toList());
        if (items.isEmpty()) {
            throw ApiException.badRequest("W PDF-ie formularza IMC nie znaleziono artykułów");
        }
        if (prepared.read()) {
            addCorrections(sourceKey, items);
            return;
        }
        Map<String, ProduceKind> kindByKey = new HashMap<>();
        prepared.kinds().forEach(kind -> kindByKey.put(ProduceCalendarService.key(kind.getName()), kind));
        List<ProduceKind> itemKinds = new ArrayList<>();
        items.forEach(item -> itemKinds.add(kindByKey.get(ProduceCalendarService.key(item.kind()))));
        List<List<String>> nameKeys = match(items, itemKinds, prepared.names());

        transaction.executeWithoutResult(status -> {
            ProduceLeafletForm form = forms.findBySourceKey(sourceKey).orElseThrow();
            if (form.getReadAt() != null) {
                return;
            }
            for (int i = 0; i < items.size(); i++) {
                ProduceLeafletModel.Item item = items.get(i);
                ProduceKind kind = itemKinds.get(i);
                lines.save(new ProduceLeafletLine(form, i + 1, item.code(), item.name(), item.pack(), item.basePrice(),
                        item.correctedBasePrice(), item.salePrice(), item.cardPrice(), item.shelfCode(), item.note(),
                        kind == null ? null : kinds.getReferenceById(kind.getId()), nameKeys.get(i)));
            }
            form.read();
        });
    }

    /** Dopisuje korekty i uwagi do zapisanych pozycji: po kodzie z formularza, a bez kodu po nazwie. */
    private void addCorrections(String sourceKey, List<ProduceLeafletModel.Item> items) {
        transaction.executeWithoutResult(status -> {
            ProduceLeafletForm form = forms.findBySourceKey(sourceKey).orElseThrow();
            for (ProduceLeafletLine line : lines.findByFormIdOrderByLineNo(form.getId())) {
                items.stream().filter(item -> line.getCode() != null ? line.getCode().equals(item.code())
                        : ProduceCalendarService.key(line.getName()).equals(ProduceCalendarService.key(item.name())))
                        .findFirst().ifPresent(item -> line.correct(item.correctedBasePrice(), item.note()));
            }
            form.correctionsChecked();
        });
    }

    /** Klucze nazw naszych artykułów dla każdej pozycji; bez zapytania, gdy żaden rodzaj nie ma jeszcze artykułów. */
    private List<List<String>> match(List<ProduceLeafletModel.Item> items, List<ProduceKind> itemKinds,
            Map<UUID, List<ProduceKindName>> names) {
        List<List<String>> result = new ArrayList<>();
        List<Integer> asked = new ArrayList<>();
        List<ProduceLeafletModel.Match> questions = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            result.add(List.of());
            List<ProduceKindName> candidates = itemKinds.get(i) == null ? List.of()
                    : names.getOrDefault(itemKinds.get(i).getId(), List.of());
            if (!candidates.isEmpty()) {
                asked.add(i);
                questions.add(new ProduceLeafletModel.Match(items.get(i).name(),
                        candidates.stream().map(ProduceKindName::getSampleName).toList()));
            }
        }
        if (!questions.isEmpty()) {
            List<List<String>> answers = model.match(questions);
            for (int i = 0; i < asked.size(); i++) {
                result.set(asked.get(i), answers.get(i).stream().map(ProduceCalendarService::key).distinct().toList());
            }
        }
        return result;
    }

    @Transactional(readOnly = true)
    public ProduceLeaflets list(ProduceLeaflets.Check check) {
        LocalDate since = LocalDate.now(StoreTime.ZONE);
        Map<String, String> sample = names.findAllWithKind().stream()
                .collect(Collectors.toMap(ProduceKindName::getNameKey, ProduceKindName::getSampleName));
        Map<UUID, List<ProduceLeaflets.Line>> byForm = lines.findSince(since).stream()
                .collect(Collectors.groupingBy(line -> line.getForm().getId(), Collectors.mapping(
                        line -> mapper.toLine(line, line.getNameKeys().stream().map(sample::get)
                                .filter(Objects::nonNull).toList()),
                        Collectors.toList())));
        List<ProduceLeafletForm> active = forms.findSince(since);
        return new ProduceLeaflets(
                active.stream().map(ProduceLeafletForm::getLastSeenAt).max(Comparator.<Instant>naturalOrder())
                        .orElse(null),
                check,
                active.stream().map(form -> mapper.toForm(form, byForm.getOrDefault(form.getId(), List.of()))).toList(),
                kinds.findActive().stream().map(mapper::toKind).toList());
    }

    @Transactional
    public void changeKind(UUID lineId, UUID kindId, UUID userId) {
        ProduceLeafletLine line = lines.findById(lineId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu z gazetki"));
        ProduceKind kind = kindId == null ? null : kinds.findById(kindId).filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono rodzaju"));
        line.changeKind(kind, users.getReferenceById(userId));
    }
}
