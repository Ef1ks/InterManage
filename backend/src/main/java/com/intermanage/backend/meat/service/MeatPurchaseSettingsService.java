package com.intermanage.backend.meat.service;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatKind;
import com.intermanage.backend.chat.service.ChatService;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.meat.dto.MeatPurchaseSettingsResponse;
import com.intermanage.backend.meat.dto.MeatScanResult;
import com.intermanage.backend.meat.entity.MeatPurchaseSettings;
import com.intermanage.backend.meat.repository.MeatPurchaseSettingsRepository;

/**
 * Ustawienia zakupu mięsa sklepu i informacja o przesłanym WZ na wybraną rozmowę czatu (grupa albo czat sklepu).
 * Wiadomość pisze osoba, która przesłała WZ; gdy nie jest w tej rozmowie, pisze ją osoba, która ją wybrała w
 * ustawieniach (z dopiskiem, kto przesłał). Błąd wysyłki nie psuje odczytu (log).
 */
@Service
public class MeatPurchaseSettingsService {

    private static final Logger log = LoggerFactory.getLogger(MeatPurchaseSettingsService.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final MeatPurchaseSettingsRepository settings;
    private final AppUserRepository users;
    private final ChatService chat;
    private final TransactionTemplate transaction;

    public MeatPurchaseSettingsService(MeatPurchaseSettingsRepository settings, AppUserRepository users,
            ChatService chat, PlatformTransactionManager transactionManager) {
        this.settings = settings;
        this.users = users;
        this.chat = chat;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public MeatPurchaseSettingsResponse get(UUID storeId, UUID userId) {
        UUID chosen = settings.findById(storeId).map(MeatPurchaseSettings::getNotifyConversationId).orElse(null);
        List<MeatPurchaseSettingsResponse.Conversation> options = options(storeId, userId);
        String name = options.stream().filter(option -> option.id().equals(chosen)).findFirst()
                .map(MeatPurchaseSettingsResponse.Conversation::name).orElse(null);
        return new MeatPurchaseSettingsResponse(chosen, name, options);
    }

    /** Wybrać można tylko rozmowę, w której się jest: wtedy jest komu napisać wiadomość. */
    @Transactional
    public MeatPurchaseSettingsResponse save(UUID storeId, UUID conversationId, UUID userId) {
        if (conversationId != null
                && options(storeId, userId).stream().noneMatch(option -> option.id().equals(conversationId))) {
            throw ApiException.badRequest("Wybierz czat tego sklepu albo grupę, w której jesteś");
        }
        MeatPurchaseSettings row = settings.findById(storeId).orElseGet(() -> new MeatPurchaseSettings(storeId));
        row.update(conversationId, users.getReferenceById(userId));
        settings.save(row);
        return get(storeId, userId);
    }

    /** Czat tego sklepu i grupy, w których jestem: grupy tego sklepu i niezależne od sklepu. */
    private List<MeatPurchaseSettingsResponse.Conversation> options(UUID storeId, UUID userId) {
        List<MeatPurchaseSettingsResponse.Conversation> result = new ArrayList<>();
        for (ChatDtos.Conversation conversation : chat.conversations(userId, storeId)) {
            boolean storeChat = conversation.kind() == ChatKind.STORE && storeId.equals(conversation.storeId());
            boolean group = conversation.kind() == ChatKind.GROUP
                    && (conversation.storeId() == null || storeId.equals(conversation.storeId()));
            if (!storeChat && !group) {
                continue;
            }
            String name = conversation.name() != null && !conversation.name().isBlank() ? conversation.name()
                    : storeChat ? "Cały sklep " + Objects.toString(conversation.storeNumber(), "") : "Grupa";
            String kind = storeChat ? "czat całego sklepu"
                    : conversation.storeId() == null ? "grupa niezależna od sklepu" : "grupa sklepu";
            result.add(new MeatPurchaseSettingsResponse.Conversation(conversation.id(), name.strip(),
                    kind + " · osób: " + conversation.memberCount()));
        }
        return result;
    }

    /** Informacja o przesłanym i odczytanym WZ na wybraną rozmowę; bez ustawienia nic. */
    public void scanned(UUID storeId, UUID userId, MeatScanResult result) {
        try {
            Target target = transaction.execute(status -> target(storeId, userId));
            if (target == null) {
                return;
            }
            String text = text(result);
            try {
                if (target.author() != null) {
                    chat.send(target.author(), target.conversationId(), text, List.of(), List.of(), null, null, null);
                    return;
                }
            } catch (ApiException e) {
                // Przesyłający nie jest w tej rozmowie: pisze osoba, która ją wybrała.
            }
            if (target.fallback() == null) {
                log.warn("Nie ma komu wysłać informacji o WZ {} na rozmowę {}", result.scanId(),
                        target.conversationId());
                return;
            }
            String by = target.authorName() == null ? "" : " · przesłał(a): " + target.authorName();
            chat.send(target.fallback(), target.conversationId(), text + by, List.of(), List.of(), null, null, null);
        } catch (RuntimeException e) {
            log.warn("Nie udało się wysłać informacji o WZ {} na czat", result.scanId(), e);
        }
    }

    private record Target(UUID conversationId, UUID author, String authorName, UUID fallback) {
    }

    private Target target(UUID storeId, UUID userId) {
        MeatPurchaseSettings row = settings.findById(storeId).orElse(null);
        if (row == null || row.getNotifyConversationId() == null) {
            return null;
        }
        AppUser author = userId == null ? null : users.findById(userId).orElse(null);
        UUID fallback = row.getUpdatedBy() == null || row.getUpdatedBy().getId().equals(userId) ? null
                : row.getUpdatedBy().getId();
        return new Target(row.getNotifyConversationId(), author == null ? null : author.getId(),
                author == null ? null : author.getDisplayName(), fallback);
    }

    static String text(MeatScanResult result) {
        String supplier = result.supplier() != null ? result.supplier().name()
                : result.readSupplierName() != null ? result.readSupplierName() : "dostawca nierozpoznany";
        StringBuilder text = new StringBuilder("Przesłano dokument WZ mięsa: ").append(supplier);
        if (result.documentNumber() != null && !result.documentNumber().isBlank()) {
            text.append(", nr ").append(result.documentNumber());
        }
        if (result.deliveryDate() != null) {
            text.append(", dostawa ").append(DATE.format(result.deliveryDate()));
        }
        text.append(", pozycji: ").append(result.lines().size());
        if (result.duplicateId() != null) {
            text.append(" (ten dokument był już wprowadzony)");
        }
        return text.toString();
    }
}
