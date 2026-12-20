package com.intermanage.backend.offer.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.mail.repository.InboundMailRepository.MailHeader;
import com.intermanage.backend.mail.service.InboundMailService;
import com.intermanage.backend.offer.dto.OfferSenderRequest;
import com.intermanage.backend.offer.dto.OfferSenderResponse;
import com.intermanage.backend.offer.dto.UnknownOfferSender;
import com.intermanage.backend.offer.entity.OfferSender;
import com.intermanage.backend.offer.mapper.SupplierOfferMapper;
import com.intermanage.backend.offer.repository.OfferSenderRepository;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;

/**
 * Lista hurtowni, od których wczytujemy oferty (wspólna dla firmy). Nowy adres od razu przegląda maile z ostatnich
 * 30 dni, których żaden moduł nie przyjął, więc oferta przysłana przed dopisaniem hurtowni wczytuje się sama.
 */
@Service
public class OfferSenderService {

    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[a-z0-9.-]+\\.[a-z]{2,}");
    private static final Pattern DOMAIN = Pattern.compile("@[a-z0-9.-]+\\.[a-z]{2,}");

    private final OfferSenderRepository senders;
    private final SupplierOfferRepository offers;
    private final AppUserRepository users;
    private final InboundMailService inbox;
    private final SupplierOfferMapper mapper;
    private final ApplicationEventPublisher events;

    public OfferSenderService(OfferSenderRepository senders, SupplierOfferRepository offers, AppUserRepository users,
            InboundMailService inbox, SupplierOfferMapper mapper, ApplicationEventPublisher events) {
        this.senders = senders;
        this.offers = offers;
        this.users = users;
        this.inbox = inbox;
        this.mapper = mapper;
        this.events = events;
    }

    /** Usunięcie albo przywrócenie hurtowni: jej towary znikają z zamawiacza albo wracają. */
    public record OfferSendersChanged() {
    }

    @Transactional(readOnly = true)
    public List<OfferSenderResponse> list() {
        List<OfferSender> active = senders.findByDeletedAtIsNullOrderByName();
        if (active.isEmpty()) {
            return List.of();
        }
        Map<UUID, Instant> last = new HashMap<>();
        offers.findLastOffers(active.stream().map(OfferSender::getId).toList())
                .forEach(row -> last.put(row.getSenderId(), row.getOfferedAt()));
        Instant today = LocalDate.now(WARSAW).atStartOfDay(WARSAW).toInstant();
        return active.stream().map(sender -> {
            Instant at = last.get(sender.getId());
            return mapper.toSender(sender, at, at != null && !at.isBefore(today));
        }).toList();
    }

    /**
     * Nadawcy maili z plikiem .txt z ostatnich 30 dni, których nie ma na liście (żaden moduł nie przyjął maila),
     * od ostatnio piszącego.
     */
    @Transactional(readOnly = true)
    public List<UnknownOfferSender> unknown() {
        List<OfferSender> active = senders.findByDeletedAtIsNullOrderByName();
        Map<String, List<MailHeader>> byAddress = new LinkedHashMap<>();
        for (MailHeader mail : inbox.unhandled()) {
            String address = mail.getFromAddress();
            if (address == null || mail.getAttachmentNames() == null
                    || !mail.getAttachmentNames().toLowerCase(Locale.ROOT).contains(".txt")
                    || active.stream().anyMatch(sender -> sender.matches(address))) {
                continue;
            }
            byAddress.computeIfAbsent(address, key -> new ArrayList<>()).add(mail);
        }
        return byAddress.entrySet().stream().map(entry -> {
            MailHeader latest = entry.getValue().stream()
                    .max(Comparator.comparing(MailHeader::getFetchedAt)).orElseThrow();
            return new UnknownOfferSender(entry.getKey(), latest.getFromName(), entry.getValue().size(),
                    latest.getSubject(), latest.getSentAt() != null ? latest.getSentAt() : latest.getFetchedAt());
        }).toList();
    }

    public OfferSenderResponse create(OfferSenderRequest request, UUID userId) {
        String address = normalize(request.address());
        OfferSender saved = save(address, request.name().strip(), userId);
        // Poza transakcją zapisu: maile wczytują się każdy w swojej, a nowa hurtownia musi już być widoczna.
        inbox.retryUnhandled();
        return list().stream().filter(sender -> sender.id().equals(saved.getId())).findFirst()
                .orElse(mapper.toSender(saved, null, false));
    }

    @Transactional
    public void delete(UUID id, UUID userId) {
        OfferSender sender = senders.findById(id).filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej hurtowni na liście."));
        sender.delete(users.getReferenceById(userId));
        events.publishEvent(new OfferSendersChanged());
    }

    @Transactional
    public OfferSenderResponse restore(UUID id) {
        OfferSender sender = senders.findById(id).filter(found -> found.getDeletedAt() != null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej usuniętej hurtowni."));
        if (senders.existsByAddressAndDeletedAtIsNull(sender.getAddress())) {
            throw ApiException.conflict("Ten adres jest już na liście hurtowni.");
        }
        sender.restore();
        events.publishEvent(new OfferSendersChanged());
        return mapper.toSender(sender, null, false);
    }

    /** Zapis w transakcji repozytorium; dwa naraz z tym samym adresem zatrzyma indeks unikalny. */
    private OfferSender save(String address, String name, UUID userId) {
        if (senders.existsByAddressAndDeletedAtIsNull(address)) {
            throw ApiException.conflict("Ten adres jest już na liście hurtowni.")
                    .withProperty("errors", Map.of("address", "Ten adres jest już na liście"));
        }
        return senders.save(new OfferSender(address, name, users.getReferenceById(userId)));
    }

    /** Adres małymi literami; domena musi zaczynać się od małpy. */
    static String normalize(String raw) {
        String address = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(address).matches() && !DOMAIN.matcher(address).matches()) {
            String message = "Wpisz adres e-mail (handlowiec@hurtownia.pl) albo domenę z małpą (@hurtownia.pl)";
            throw ApiException.badRequest(message).withProperty("errors", Map.of("address", message));
        }
        return address;
    }
}
