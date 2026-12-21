package com.intermanage.backend.bakery.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.bakery.dto.BakeryComparison;
import com.intermanage.backend.bakery.dto.BakeryCorrespondence;
import com.intermanage.backend.bakery.dto.BakeryMailDraft;
import com.intermanage.backend.bakery.dto.BakeryMailItem;
import com.intermanage.backend.bakery.dto.BakeryMailMessage;
import com.intermanage.backend.bakery.dto.BakeryMailRequest;
import com.intermanage.backend.bakery.entity.BakeryCheck;
import com.intermanage.backend.bakery.entity.BakeryCheckInvoice;
import com.intermanage.backend.bakery.entity.BakeryMail;
import com.intermanage.backend.bakery.entity.BakeryWz;
import com.intermanage.backend.bakery.repository.BakeryCheckRepository;
import com.intermanage.backend.bakery.repository.BakeryMailRepository;
import com.intermanage.backend.bakery.repository.BakeryWzRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.mail.component.MailboxSender;
import com.intermanage.backend.mail.component.ReceivedMail;
import com.intermanage.backend.mail.entity.InboundMail;
import com.intermanage.backend.mail.repository.InboundMailRepository;
import com.intermanage.backend.mail.service.InboundMailService;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.service.SupplierDirectoryService;

/**
 * Błędy weryfikacji piekarni wysyłane mailem do piekarni i korespondencja z nią. Maile idą ze skrzynki ofert
 * ({@link MailboxSender}), więc odpowiedzi piekarni przychodzą na nią i są tu widoczne (poczta przychodząca,
 * {@link InboundMailService}). Wysłanie błędów faktury stawia ją w stan „czeka na korektę”.
 */
@Service
public class BakeryMailService {

    /** Korespondencja z tylu dni. */
    static final int DAYS = 90;

    /** Darmowe skrzynki: sama domena nie mówi, że to ta piekarnia. */
    private static final Set<String> PUBLIC_DOMAINS = Set.of("gmail.com", "googlemail.com", "wp.pl", "o2.pl",
            "onet.pl", "onet.eu", "op.pl", "interia.pl", "interia.eu", "poczta.fm", "tlen.pl", "gazeta.pl",
            "vp.pl", "yahoo.com", "outlook.com", "hotmail.com", "live.com", "icloud.com", "me.com", "proton.me",
            "protonmail.com", "poczta.onet.pl", "buziaczek.pl", "autograf.pl", "int.pl");

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final BakeryCheckRepository checks;
    private final BakeryWzRepository wzs;
    private final BakeryMailRepository mails;
    private final BakeryComparisonService comparison;
    private final SupplierDirectoryService supplierDirectory;
    private final MailboxSender sender;
    private final InboundMailRepository inbound;
    private final InboundMailService inboundService;
    private final AppUserRepository users;
    private final TransactionTemplate transaction;

    public BakeryMailService(BakeryCheckRepository checks, BakeryWzRepository wzs, BakeryMailRepository mails,
            BakeryComparisonService comparison, SupplierDirectoryService supplierDirectory, MailboxSender sender,
            InboundMailRepository inbound, InboundMailService inboundService, AppUserRepository users,
            PlatformTransactionManager transactionManager) {
        this.checks = checks;
        this.wzs = wzs;
        this.mails = mails;
        this.comparison = comparison;
        this.supplierDirectory = supplierDirectory;
        this.sender = sender;
        this.inbound = inbound;
        this.inboundService = inboundService;
        this.users = users;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    private record DraftInput(String to, String storeName, String userName, KsefInvoice invoice, List<String> wz) {
    }

    /**
     * Mail z błędami faktury do poprawienia przed wysłaniem: zwroty z WZ, których korekta nie objęła, i różnice
     * między WZ a fakturą. Porównanie obejmuje całą weryfikację, bo zwykle ma jedną fakturę.
     */
    public BakeryMailDraft draft(UUID storeId, UUID id, UUID invoiceId, UUID userId) {
        DraftInput input = transaction.execute(status -> {
            BakeryCheck check = check(storeId, id);
            BakeryCheckInvoice link = link(check, invoiceId);
            List<String> numbers = wzs.findWithLines(List.of(id)).stream()
                    .filter(wz -> wz.getSourceInvoice() != null && wz.getSourceInvoice().getId().equals(invoiceId))
                    .map(BakeryWz::getNumber).filter(Objects::nonNull).toList();
            return new DraftInput(supplierDirectory.complaintsEmail(storeId, check.getSupplier().getId()),
                    check.getSupplier().getStore().getName(), users.findById(userId).map(user -> user.getDisplayName())
                            .orElse(null), link.getInvoice(), numbers);
        });
        BakeryComparison result = comparison.compare(storeId, id);
        List<String> notCorrected = new ArrayList<>();
        List<String> overbilled = new ArrayList<>();
        List<String> underbilled = new ArrayList<>();
        for (BakeryComparison.Row row : result.rows()) {
            if (row.status() == BakeryComparison.Status.NO_ARTICLE) {
                continue;
            }
            String name = row.name() != null ? row.name() : row.key();
            BigDecimal missing = row.returnDifference();
            if (missing != null && missing.signum() > 0) {
                notCorrected.add("- " + name + ": zwrot na WZ " + quantity(row.returnQuantity()) + ", w korekcie "
                        + quantity(row.correctionQuantity() == null ? BigDecimal.ZERO : row.correctionQuantity().negate())
                        + ", brakuje " + quantity(missing) + value(row.returnDifferenceValue()));
            }
            // Dostawca, który rozlicza zwrot na WZ albo fakturze, fakturuje WZ po odliczeniu zwrotu.
            BigDecimal wz = row.wzPurchase() == null ? BigDecimal.ZERO : row.wzPurchase();
            BigDecimal billed = row.invoiceQuantity();
            if (billed != null && billed.compareTo(wz) != 0) {
                BigDecimal difference = billed.subtract(wz);
                BigDecimal money = row.price() == null ? null : difference.abs().multiply(row.price());
                String line = "- " + name + ": na WZ " + quantity(wz)
                        + (row.settledReturn() != null && row.settledReturn().signum() != 0
                                ? " (po zwrocie " + quantity(row.settledReturn()) + ")" : "")
                        + ", na fakturze " + quantity(billed)
                        + ", różnica " + quantity(difference.abs()) + value(money);
                (difference.signum() > 0 ? overbilled : underbilled).add(line);
            }
        }
        KsefInvoice invoice = input.invoice();
        StringBuilder body = new StringBuilder("Dzień dobry,\n\n");
        body.append("sprawdziliśmy fakturę ").append(invoice.getInvoiceNumber());
        if (invoice.getIssueDate() != null) {
            body.append(" z ").append(DATE.format(invoice.getIssueDate()));
        }
        if (!input.wz().isEmpty()) {
            body.append(" (WZ ").append(String.join(", ", input.wz())).append(')');
        }
        body.append(" z dokumentami WZ.");
        int errors = notCorrected.size() + overbilled.size() + underbilled.size();
        if (errors == 0) {
            body.append(" Nie znaleźliśmy różnic.\n");
        } else {
            body.append(" Nie zgadzają się:\n");
            section(body, "Zwroty nieujęte w korekcie (towar oddany na WZ, a nie ma go w korekcie):", notCorrected);
            section(body, "Na fakturze więcej niż na WZ:", overbilled);
            section(body, "Na fakturze mniej niż na WZ:", underbilled);
            body.append("\nProsimy o korektę faktury ").append(invoice.getInvoiceNumber()).append(".\n");
        }
        body.append("\nPozdrawiamy\n");
        if (input.userName() != null) {
            body.append(input.userName()).append('\n');
        }
        body.append(input.storeName());
        return new BakeryMailDraft(input.to(), "Faktura " + invoice.getInvoiceNumber() + " – "
                + (errors == 0 ? "weryfikacja z WZ" : "prośba o korektę") + " – " + input.storeName(),
                body.toString(), errors);
    }

    private static void section(StringBuilder body, String title, List<String> lines) {
        if (!lines.isEmpty()) {
            body.append('\n').append(title).append('\n');
            lines.forEach(line -> body.append(line).append('\n'));
        }
    }

    private static String quantity(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return (stripped.scale() < 0 ? stripped.setScale(0) : stripped).toPlainString().replace('.', ',');
    }

    private static String value(BigDecimal money) {
        return money == null || money.signum() == 0 ? ""
                : " (" + money.abs().setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',') + " zł netto)";
    }

    private record SendInput(UUID supplierId, String storeName, List<String> references, String inReplyTo) {
    }

    /**
     * Wysyła mail do piekarni ze skrzynki ofert i zapisuje go w korespondencji. Mail z fakturą stawia ją w stan
     * „czeka na korektę”. Serwer poczty, który nie przyjął maila, nic nie zapisuje.
     */
    public BakeryMailItem send(UUID storeId, UUID id, BakeryMailRequest request, UUID userId) {
        String to = request.to().strip().toLowerCase(Locale.ROOT);
        SendInput input = transaction.execute(status -> {
            BakeryCheck check = check(storeId, id);
            if (request.invoiceId() != null) {
                link(check, request.invoiceId());
            }
            List<String> references = new ArrayList<>(
                    mails.findMessageIds(storeId, check.getSupplier().getId()));
            String inReplyTo = null;
            if (request.replyToId() != null) {
                InboundMail replied = inbound.findById(request.replyToId())
                        .orElseThrow(() -> ApiException.notFound("Nie znaleziono maila, na który odpowiadasz"));
                inReplyTo = replied.getMessageId().startsWith("<") ? replied.getMessageId() : null;
                if (inReplyTo != null) {
                    references.add(inReplyTo);
                }
            }
            return new SendInput(check.getSupplier().getId(), check.getSupplier().getStore().getName(),
                    references.size() > 20 ? references.subList(references.size() - 20, references.size())
                            : references, inReplyTo);
        });
        if (!sender.configured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Wysyłka maili nie jest ustawiona (skrzynka ofert bez SMTP)");
        }
        MailboxSender.Sent sent;
        try {
            sent = sender.send(to, request.subject().strip(), request.body(), input.inReplyTo(),
                    input.references(), input.storeName());
        } catch (MailboxSender.Failure e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
        return transaction.execute(status -> {
            BakeryCheck check = check(storeId, id);
            KsefInvoice invoice = null;
            if (request.invoiceId() != null) {
                BakeryCheckInvoice link = link(check, request.invoiceId());
                link.requestCorrection(users.getReferenceById(userId));
                invoice = link.getInvoice();
            }
            InboundMail replied = request.replyToId() == null ? null : inbound.getReferenceById(request.replyToId());
            BakeryMail mail = mails.saveAndFlush(new BakeryMail(check, invoice, sent.from(), to,
                    request.subject().strip(), request.body(), sent.messageId(), replied,
                    users.getReferenceById(userId)));
            return item(mail);
        });
    }

    /** Wysłane z aplikacji i odebrane od piekarni (adres z kontaktów, wcześniejszych maili albo jej domena). */
    @Transactional(readOnly = true)
    public BakeryCorrespondence correspondence(UUID storeId, UUID id) {
        BakeryCheck check = check(storeId, id);
        Supplier supplier = check.getSupplier();
        String email = supplierDirectory.complaintsEmail(storeId, supplier.getId());
        Instant since = Instant.now().minus(Duration.ofDays(DAYS));
        List<BakeryMail> sent = mails.findOfSupplier(storeId, supplier.getId(), since);
        Set<String> addresses = addresses(email, sent);
        List<BakeryMailItem> items = new ArrayList<>(sent.stream().map(BakeryMailService::item).toList());
        inbound.findHeadersSince(since).stream().filter(header -> matches(addresses, header.getFromAddress()))
                .map(header -> new BakeryMailItem(header.getId(), false, header.getFromAddress(),
                        header.getFromName(), sender.address(), header.getSubject(),
                        header.getSentAt() != null ? header.getSentAt() : header.getFetchedAt(), null, null,
                        header.getAttachmentNames()))
                .forEach(items::add);
        items.sort(Comparator.comparing(BakeryMailItem::date, Comparator.nullsLast(Comparator.reverseOrder())));
        return new BakeryCorrespondence(email, sender.address(), inboundService.configured(), DAYS, items);
    }

    /** Cały mail z korespondencji tej piekarni (obcego nie oddaje). */
    @Transactional(readOnly = true)
    public BakeryMailMessage message(UUID storeId, UUID id, UUID mailId, boolean outgoing) {
        BakeryCheck check = check(storeId, id);
        Supplier supplier = check.getSupplier();
        if (outgoing) {
            BakeryMail mail = mails.findOfSupplier(storeId, supplier.getId(), mailId)
                    .orElseThrow(() -> ApiException.notFound("Nie znaleziono maila"));
            return new BakeryMailMessage(item(mail), mail.getBody());
        }
        InboundMail mail = inbound.findById(mailId).orElseThrow(() -> ApiException.notFound("Nie znaleziono maila"));
        Set<String> addresses = addresses(supplierDirectory.complaintsEmail(storeId, supplier.getId()),
                mails.findOfSupplier(storeId, supplier.getId(), Instant.EPOCH));
        if (!matches(addresses, mail.getFromAddress())) {
            throw ApiException.notFound("Nie znaleziono maila");
        }
        String text;
        try {
            text = ReceivedMail.readableText(mail.getRaw());
        } catch (IllegalArgumentException e) {
            text = "Nie udało się odczytać treści maila.";
        }
        return new BakeryMailMessage(new BakeryMailItem(mail.getId(), false, mail.getFromAddress(), mail.getFromName(),
                sender.address(), mail.getSubject(), mail.getSentAt() != null ? mail.getSentAt() : mail.getFetchedAt(),
                null, null, mail.getAttachmentNames()), text);
    }

    /** Pobiera nowe maile ze skrzynki (odpowiedzi piekarni) i oddaje korespondencję. */
    public BakeryCorrespondence refresh(UUID storeId, UUID id) {
        transaction.execute(status -> check(storeId, id));
        if (inboundService.configured()) {
            try {
                inboundService.fetch(false);
            } catch (ApiException e) {
                // Pobieranie trwa w tle: korespondencja z tego, co już jest.
                if (e.getStatus() != HttpStatus.CONFLICT) {
                    throw e;
                }
            }
        }
        return transaction.execute(status -> correspondence(storeId, id));
    }

    /** Pracownik zamyka sprawę korekty (np. piekarnia wyjaśniła mailem) albo otwiera ją z powrotem. */
    @Transactional
    public void closeCorrection(UUID storeId, UUID id, UUID invoiceId, boolean close, UUID userId) {
        BakeryCheckInvoice link = link(check(storeId, id), invoiceId);
        if (close) {
            link.closeCorrection(users.getReferenceById(userId));
        } else {
            link.reopenCorrection();
        }
    }

    /** E-mail piekarni do reklamacji: kontakt „reklamacje” w karcie dostawcy. */
    public void setSupplierEmail(UUID storeId, UUID supplierId, String email, UUID userId) {
        supplierDirectory.setComplaintsEmail(storeId, supplierId, email, userId);
    }

    private static Set<String> addresses(String email, List<BakeryMail> sent) {
        Set<String> addresses = new HashSet<>();
        if (email != null) {
            addresses.add(email.strip().toLowerCase(Locale.ROOT));
        }
        sent.forEach(mail -> addresses.add(mail.getToAddress().toLowerCase(Locale.ROOT)));
        return addresses;
    }

    /** Ten sam adres albo ta sama domena firmowa (biuro@ i faktury@ jednej piekarni). */
    static boolean matches(Set<String> addresses, String from) {
        if (from == null) {
            return false;
        }
        String address = from.toLowerCase(Locale.ROOT);
        if (addresses.contains(address)) {
            return true;
        }
        String domain = domain(address);
        return domain != null && !PUBLIC_DOMAINS.contains(domain)
                && addresses.stream().anyMatch(known -> domain.equals(domain(known)));
    }

    private static String domain(String address) {
        int at = address.lastIndexOf('@');
        return at < 0 || at == address.length() - 1 ? null : address.substring(at + 1);
    }

    private static BakeryMailItem item(BakeryMail mail) {
        return new BakeryMailItem(mail.getId(), true, mail.getFromAddress(), null, mail.getToAddress(),
                mail.getSubject(), mail.getSentAt(), mail.getInvoice() != null ? mail.getInvoice().getInvoiceNumber()
                        : null, mail.getSentBy() != null ? mail.getSentBy().getDisplayName() : null, null);
    }

    private BakeryCheck check(UUID storeId, UUID id) {
        BakeryCheck check = checks.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono weryfikacji"));
        if (check.isDeleted()) {
            throw ApiException.notFound("Ta weryfikacja jest usunięta");
        }
        return check;
    }

    private BakeryCheckInvoice link(BakeryCheck check, UUID invoiceId) {
        return checks.findInvoices(List.of(check.getId())).stream()
                .filter(link -> link.getInvoice().getId().equals(invoiceId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Ta faktura nie jest przypięta do weryfikacji"));
    }
}
