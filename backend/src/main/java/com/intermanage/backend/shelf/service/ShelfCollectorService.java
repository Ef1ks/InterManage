package com.intermanage.backend.shelf.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.intermanage.backend.collector.service.StoreCollectorService.CollectorContext;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.shelf.component.ExpiryScoring;
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.dto.ShelfDtos.BatchAction;
import com.intermanage.backend.shelf.entity.BatchSource;
import com.intermanage.backend.shelf.entity.BatchStatus;
import com.intermanage.backend.shelf.entity.ProductBatch;
import com.intermanage.backend.shelf.entity.MapElement;
import com.intermanage.backend.shelf.entity.Shelf;
import com.intermanage.backend.shelf.entity.ShelfCollectorAction;
import com.intermanage.backend.shelf.entity.ShelfRound;
import com.intermanage.backend.shelf.repository.ShelfCollectorActionRepository;
import com.intermanage.backend.shelf.repository.ShelfProductRepository;
import com.intermanage.backend.shelf.repository.BatchMovementRepository;

/**
 * Dane i wyniki dat ważności dla kolektora (Windows CE, bez JSON-a i bez logowania osoby). Kolektor ma sieć tylko na
 * podstawce, więc pobiera wszystko naraz (partie do strażnika dat, reguły pytania o stare sztuki, obchody), a akcje
 * zbiera w kolejce i wysyła przy kolejnym odłożeniu. Każda akcja ma identyfikator z kolektora, więc powtórzona wysyłka
 * niczego nie dubluje, a błędna linia nie zatrzymuje pozostałych.
 */
@Service
public class ShelfCollectorService {

    private static final Logger log = LoggerFactory.getLogger(ShelfCollectorService.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    static final int MAX_ACTIONS = 5000;

    private final ShelfFeatureService features;
    private final ExpiryService expiry;
    private final ShelfRoundService rounds;
    private final BatchMovementRepository movements;
    private final ShelfMapService map;
    private final ShelfCollectorActionRepository shelfActions;

    public ShelfCollectorService(ShelfFeatureService features, ExpiryService expiry, ShelfRoundService rounds,
            BatchMovementRepository movements, ShelfMapService map, ShelfCollectorActionRepository shelfActions) {
        this.map = map;
        this.shelfActions = shelfActions;
        this.features = features;
        this.expiry = expiry;
        this.rounds = rounds;
        this.movements = movements;
    }

    public record Result(int accepted, int skipped) {
    }

    public boolean enabled(CollectorContext collector) {
        return features.isEnabled(collector.storeId());
    }

    public int waitingRounds(CollectorContext collector) {
        return enabled(collector) ? rounds.waiting(collector.collectorId()).size() : 0;
    }

    /**
     * Wszystko do pracy bez sieci, wiersz na rekord, pola po tabulatorze:
     * {@code D dni}, {@code R C|I kod dni pytaj}, {@code B id itm8 data ilość A|D B|C|W potwierdzona},
     * {@code O id nazwa} (obchody czekające na ten kolektor).
     */
    public String data(CollectorContext collector) {
        features.require(collector.storeId());
        UUID storeId = collector.storeId();
        ExpiryService.RuleSet rules = expiry.ruleSet(storeId);
        StringBuilder text = new StringBuilder();
        text.append("D\t").append(rules.defaultDays()).append('\n');
        rules.byCode().forEach((code, rule) -> rule(text, "C", code, rule));
        rules.byItm8().forEach((itm8, rule) -> rule(text, "I", itm8, rule));
        for (ProductBatch batch : expiry.allOpen(storeId)) {
            text.append("B\t").append(batch.getId()).append('\t').append(batch.getItm8()).append('\t')
                    .append(DAY.format(batch.getExpiryDate())).append('\t').append(number(batch.getCurrentQty()))
                    .append('\t').append(batch.getStatus() == BatchStatus.DISCOUNTED ? "D" : "A").append('\t')
                    .append(batch.getSource().name().charAt(0)).append('\t')
                    .append(batch.getConfirmedAt() == null ? "0" : "1").append('\n');
        }
        // Mapa: regały i palety z kodami, półki z kodami i produkty na półkach (skan kodu otwiera półkę).
        ShelfMapService.Structure structure = map.structure(storeId);
        Map<UUID, MapElement> elements = new HashMap<>();
        structure.elements().forEach(element -> elements.put(element.getId(), element));
        for (MapElement element : structure.elements()) {
            if (!element.getKind().holdsProducts()) {
                continue;
            }
            MapElement aisle = element.getAisleId() == null ? null : elements.get(element.getAisleId());
            text.append("K\t").append(element.getId()).append('\t').append(clean(element.getCode())).append('\t')
                    .append(clean(element.getName())).append('\t').append(aisle == null ? "" : clean(aisle.getName()))
                    .append('\t').append(element.getKind().name()).append('\t')
                    .append(aisle == null ? 9999 : aisle.getRouteOrder()).append('\t').append(element.getRouteOrder())
                    .append('\n');
        }
        for (Shelf shelf : structure.shelves()) {
            text.append("S\t").append(shelf.getId()).append('\t').append(clean(shelf.getCode())).append('\t')
                    .append(shelf.getElementId()).append('\t').append(shelf.getPosition()).append('\n');
        }
        for (ShelfProductRepository.CollectorItemRow item : structure.items()) {
            text.append("P\t").append(item.getShelfId()).append('\t').append(item.getItm8()).append('\t')
                    .append(clean(item.getEan())).append('\t').append(clean(item.getName())).append('\n');
        }
        for (ShelfRound round : rounds.waiting(collector.collectorId())) {
            text.append("O\t").append(round.getId()).append('\t').append(clean(round.getName())).append('\n');
        }
        return text.toString();
    }

    /**
     * Wersja danych kolektora: skrót treści {@link #data}. Kolektor od 1.16.0 dostaje ją w {@code /api/collector/status}
     * ({@code shelfv}) i w nagłówku {@code X-Shelf-Version} odpowiedzi z danymi, a dane pobiera tylko po jej zmianie
     * (dawniej przy każdym sprawdzeniu na podstawce).
     */
    public static String version(String data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(data.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Wersja danych kolektora albo pusto, gdy daty ważności są wyłączone. */
    public String dataVersion(CollectorContext collector) {
        return enabled(collector) ? version(data(collector)) : "";
    }

    private static void rule(StringBuilder text, String kind, String key, ExpiryScoring.Rule rule) {
        text.append("R\t").append(kind).append('\t').append(key).append('\t').append(rule.alertDays()).append('\t')
                .append(rule.askLegacy() ? "1" : "0").append('\n');
    }

    /**
     * Lista obchodu: {@code L nr id itm8 ean nazwa marka miejsce data ilość stare ryzyko wskaźnik A|D sprzedano},
     * ryzyko H (czerwone), M (żółte), L (prawdopodobnie zeszło).
     */
    public String round(CollectorContext collector, UUID id) {
        features.require(collector.storeId());
        StringBuilder text = new StringBuilder();
        for (ShelfDtos.RoundLine line : rounds.download(collector.storeId(), collector.collectorId(), id)) {
            ShelfDtos.BatchItem batch = line.batch();
            text.append("L\t").append(line.order()).append('\t').append(batch.id()).append('\t')
                    .append(batch.itm8()).append('\t').append(clean(batch.ean())).append('\t')
                    .append(clean(batch.name())).append('\t').append(clean(batch.brand())).append('\t')
                    .append(clean(line.location())).append('\t').append(DAY.format(batch.expiryDate())).append('\t')
                    .append(number(batch.currentQty())).append('\t').append(number(batch.legacyQty())).append('\t')
                    .append(risk(batch.risk())).append('\t').append(number(batch.score())).append('\t')
                    .append(batch.status() == BatchStatus.DISCOUNTED ? "D" : "A").append('\t')
                    .append(number(batch.sold())).append('\t')
                    .append(line.shelfId() == null ? "" : line.shelfId().toString()).append('\n');
        }
        return text.toString();
    }

    public void finished(CollectorContext collector, UUID id) {
        features.require(collector.storeId());
        rounds.finished(collector.storeId(), collector.collectorId(), id);
    }

    /**
     * Akcje z kolektora, wiersz na akcję: {@code idAkcji akcja idPartii itm8 data ilość stare idObchodu chwila}.
     * Akcje: NEW (wyłożenie), CONFIRM (partia z bazy), DEPLETED, DISCOUNTED, WRITTEN_OFF, ADJUST.
     */
    public Result actions(CollectorContext collector, String text) {
        features.require(collector.storeId());
        String[] rows = (text == null ? "" : text).split("\n");
        if (rows.length > MAX_ACTIONS) {
            throw ApiException.badRequest("Za dużo akcji naraz");
        }
        int accepted = 0;
        int skipped = 0;
        for (String raw : rows) {
            String row = raw.replace("\r", "");
            if (row.isBlank()) {
                continue;
            }
            try {
                if (apply(collector, row.split("\t", -1))) {
                    accepted++;
                } else {
                    skipped++;
                }
            } catch (ApiException | IllegalArgumentException | DateTimeParseException e) {
                // Partia zamknięta w przeglądarce, zły kod: akcja przepada, reszta idzie dalej.
                log.info("Akcja z kolektora {} pominięta ({}): {}", collector.name(), e.getMessage(), row);
                skipped++;
            }
        }
        return new Result(accepted, skipped);
    }

    private boolean apply(CollectorContext collector, String[] fields) {
        if (fields.length < 9) {
            throw new IllegalArgumentException("Za mało pól");
        }
        UUID clientId = UUID.fromString(fields[0]);
        String action = fields[1];
        if (action.startsWith("SHELF_")) {
            return shelfAction(collector, clientId, action, fields);
        }
        if (movements.existsByClientId(clientId)) {
            return false;
        }
        UUID roundId = fields[7].isBlank() ? null : UUID.fromString(fields[7]);
        Instant at = fields[8].isBlank() ? Instant.now()
                : LocalDateTime.parse(fields[8], TIME).atZone(StoreTime.ZONE).toInstant();
        if (at.isAfter(Instant.now())) {
            at = Instant.now();
        }
        UUID author = rounds.author(collector.storeId(), collector.collectorId(), roundId);
        ExpiryService.Actor actor = new ExpiryService.Actor(author, collector.collectorId(), clientId, at);
        BigDecimal quantity = decimal(fields[5]);
        LocalDate date = fields[4].isBlank() ? null : LocalDate.parse(fields[4], DAY);
        if ("NEW".equals(action)) {
            if (date == null || quantity == null) {
                throw new IllegalArgumentException("Wyłożenie bez daty albo ilości");
            }
            expiry.create(collector.storeId(), new ShelfDtos.NewBatchRequest(fields[3], date, quantity,
                    decimal(fields[6])), BatchSource.COLLECTOR, actor);
            return true;
        }
        BatchAction batchAction = BatchAction.valueOf(action);
        expiry.act(collector.storeId(), UUID.fromString(fields[2]),
                new ShelfDtos.BatchActionRequest(batchAction, quantity, date, "Z kolektora"), actor);
        return true;
    }

    /**
     * Układanie półki z kolektora: {@code SHELF_ADD} (zeskanowany artykuł stoi na półce), {@code SHELF_REMOVE}
     * (zdjęty) i {@code SHELF_CLEAR} (cała półka pusta, np. przeniesiona). Pole partii niesie id półki.
     */
    private boolean shelfAction(CollectorContext collector, UUID clientId, String action, String[] fields) {
        if (shelfActions.existsById(clientId)) {
            return false;
        }
        UUID shelfId = UUID.fromString(fields[2]);
        String itm8 = fields[3].isBlank() ? null : fields[3].trim();
        switch (action) {
            case "SHELF_ADD" -> map.add(collector.storeId(), shelfId, required(itm8), null);
            case "SHELF_REMOVE" -> map.removeItm8(collector.storeId(), shelfId, required(itm8), null);
            case "SHELF_CLEAR" -> map.clear(collector.storeId(), shelfId, null);
            default -> throw new IllegalArgumentException("Nieznana akcja " + action);
        }
        shelfActions.save(new ShelfCollectorAction(clientId, collector.storeId(), collector.collectorId(), action,
                shelfId, itm8, Instant.now()));
        return true;
    }

    private static String required(String itm8) {
        if (itm8 == null) {
            throw new IllegalArgumentException("Brak ITM8");
        }
        return itm8;
    }

    private static BigDecimal decimal(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        BigDecimal result = new BigDecimal(value.replace(',', '.'));
        if (result.signum() < 0 || result.compareTo(new BigDecimal("999999")) > 0) {
            throw new IllegalArgumentException("Zła ilość " + value);
        }
        return result;
    }

    private static String risk(ExpiryScoring.Risk risk) {
        if (risk == null) {
            return "L";
        }
        return switch (risk) {
            case HIGH_RISK -> "H";
            case MEDIUM_RISK -> "M";
            case LIKELY_SOLD -> "L";
        };
    }

    private static String number(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    private static String clean(String text) {
        return text == null ? "" : text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** Obchody czekające na kolektor (dla przeglądarki i testów). */
    public List<ShelfRound> waiting(CollectorContext collector) {
        return rounds.waiting(collector.collectorId());
    }
}
