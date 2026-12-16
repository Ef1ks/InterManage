package com.intermanage.backend.assistant.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.dto.AiUsageSummary;
import com.intermanage.backend.assistant.component.AssistantArticles;
import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.assistant.component.AssistantTools;
import com.intermanage.backend.assistant.dto.AssistantArticle;
import com.intermanage.backend.assistant.dto.AssistantAskRequest;
import com.intermanage.backend.assistant.dto.AssistantConversationResponse;
import com.intermanage.backend.assistant.dto.AssistantConversationSummary;
import com.intermanage.backend.assistant.dto.AssistantMessageResponse;
import com.intermanage.backend.assistant.dto.AssistantReply;
import com.intermanage.backend.assistant.dto.AssistantStatus;
import com.intermanage.backend.assistant.dto.AssistantToolCall;
import com.intermanage.backend.assistant.entity.AssistantConversation;
import com.intermanage.backend.assistant.entity.AssistantMessage;
import com.intermanage.backend.assistant.entity.AssistantRole;
import com.intermanage.backend.assistant.mapper.AssistantMapper;
import com.intermanage.backend.assistant.repository.AssistantConversationRepository;
import com.intermanage.backend.assistant.repository.AssistantMessageRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.sales.service.SalesReportService;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Rozmowa z asystentem AI. Pytanie idzie do modelu z wcześniejszymi wiadomościami rozmowy, instrukcją i opisem
 * narzędzi dostępnych osobie ({@link AssistantTools}); gdy model prosi o wywołanie narzędzia, wykonujemy je i
 * odsyłamy wynik, aż odpowie tekstem (najwyżej {@link #MAX_STEPS} rund). Odpowiedź dostaje karty artykułów, o które
 * pytano. Pętla działa bez transakcji (model odpowiada sekundami), zapis rozmowy dopiero po odpowiedzi, więc błąd
 * modelu nie zostawia pustej rozmowy.
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    /** Najwięcej rund z narzędziami na jedno pytanie. */
    static final int MAX_STEPS = 8;
    /** Ile ostatnich wiadomości rozmowy idzie do modelu jako kontekst. */
    static final int HISTORY_MESSAGES = 20;
    /** Najwięcej rozmów na liście. */
    static final int CONVERSATION_LIMIT = 100;

    private static final TypeReference<List<AssistantArticle>> ARTICLES = new TypeReference<>() {
    };
    private static final TypeReference<List<AssistantToolCall>> CALLS = new TypeReference<>() {
    };

    private final AssistantModel model;
    private final AssistantTools tools;
    private final AssistantArticles articles;
    private final AssistantConversationRepository conversations;
    private final AssistantMessageRepository messages;
    private final AssistantMapper mapper;
    private final SalesReportService salesReports;
    private final JsonMapper json;

    public AssistantService(AssistantModel model, AssistantTools tools, AssistantArticles articles,
            AssistantConversationRepository conversations, AssistantMessageRepository messages,
            AssistantMapper mapper, SalesReportService salesReports, JsonMapper json) {
        this.model = model;
        this.tools = tools;
        this.articles = articles;
        this.conversations = conversations;
        this.messages = messages;
        this.mapper = mapper;
        this.salesReports = salesReports;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public AssistantStatus status(UUID storeId, UUID userId) {
        List<AssistantConversationSummary> list = conversations
                .findByStoreIdAndUserIdAndDeletedAtIsNullOrderByUpdatedAtDesc(storeId, userId,
                        Limit.of(CONVERSATION_LIMIT))
                .stream().map(mapper::toSummary).toList();
        return new AssistantStatus(model.configured(), salesReports.overview(storeId).lastSaleDate(), list);
    }

    @Transactional(readOnly = true)
    public AssistantConversationResponse conversation(UUID storeId, UUID userId, UUID conversationId) {
        AssistantConversation conversation = find(storeId, userId, conversationId);
        return mapper.toConversation(conversation, messages.findByConversationIdOrderByCreatedAtAscIdAsc(
                conversation.getId()).stream().map(this::toResponse).toList());
    }

    @Transactional
    public void delete(UUID storeId, UUID userId, UUID conversationId) {
        find(storeId, userId, conversationId).markDeleted();
    }

    @Transactional
    public AssistantConversationSummary restore(UUID storeId, UUID userId, UUID conversationId) {
        AssistantConversation conversation = conversations.findByIdAndStoreIdAndUserId(conversationId, storeId, userId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej rozmowy"));
        conversation.restore();
        return mapper.toSummary(conversation);
    }

    /** Pytanie do asystenta; bez {@code conversationId} nowa rozmowa z pytaniem jako tytułem. */
    public AssistantReply ask(UUID storeId, AppUserPrincipal principal, AssistantAskRequest request) {
        if (!model.configured()) {
            throw ApiException.conflict("Asystent AI nie jest skonfigurowany (brak klucza Gemini)");
        }
        String question = request.question().strip();
        AssistantConversation existing = request.conversationId() == null ? null
                : find(storeId, principal.getId(), request.conversationId());
        List<Map<String, Object>> contents = new ArrayList<>();
        if (existing != null) {
            List<AssistantMessage> earlier = messages.findByConversationIdOrderByCreatedAtAscIdAsc(existing.getId());
            for (AssistantMessage message : earlier.subList(Math.max(0, earlier.size() - HISTORY_MESSAGES),
                    earlier.size())) {
                contents.add(text(message.getRole() == AssistantRole.USER ? "user" : "model", message.getContent()));
            }
        }
        contents.add(text("user", question));

        AssistantTools.Context context = new AssistantTools.Context(storeId, principal);
        AiUsageMeter.Scope usage = AiUsageMeter.scope(storeId, principal.getId());
        String answer;
        try {
            answer = AiUsageMeter.call(usage, () -> converse(storeId, principal, contents, context));
        } catch (GeminiJsonClient.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Asystent nie odpowiedział", e);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Asystent nie odpowiedział, spróbuj jeszcze raz");
        }
        List<AssistantArticle> cards = context.canSeeArticles() ? articles.load(storeId, context.articles())
                : List.of();
        AiUsageSummary summary = usage.summary();

        AssistantConversation conversation = existing != null ? existing
                : conversations.save(new AssistantConversation(storeId, principal.getId(), question));
        conversation.touch();
        conversations.save(conversation);
        AssistantMessage asked = messages.save(
                new AssistantMessage(conversation.getId(), AssistantRole.USER, question, null, null, null));
        AssistantMessage answered = messages.save(new AssistantMessage(conversation.getId(), AssistantRole.ASSISTANT,
                answer, cards.isEmpty() ? null : json.writeValueAsString(cards),
                context.calls().isEmpty() ? null : json.writeValueAsString(context.calls()),
                summary == null ? null : Math.toIntExact(Math.min(summary.totalTokens(), Integer.MAX_VALUE))));
        return new AssistantReply(mapper.toSummary(conversation), toResponse(asked), toResponse(answered), summary);
    }

    /** Rundy z modelem: wywołania narzędzi, aż model odpowie tekstem. */
    private String converse(UUID storeId, AppUserPrincipal principal, List<Map<String, Object>> contents,
            AssistantTools.Context context) {
        List<Map<String, Object>> declarations = tools.declarations(principal);
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("systemInstruction", Map.of("parts", List.of(Map.of("text", instruction(storeId,
                declarations.isEmpty())))));
        if (!declarations.isEmpty()) {
            base.put("tools", List.of(Map.of("functionDeclarations", declarations)));
        }
        base.put("generationConfig", Map.of("thinkingConfig", Map.of("thinkingLevel", "low")));
        for (int step = 0; step < MAX_STEPS; step++) {
            Map<String, Object> body = new LinkedHashMap<>(base);
            body.put("contents", contents);
            JsonNode content = model.generate(body).path("candidates").path(0).path("content");
            List<JsonNode> calls = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            for (JsonNode part : content.path("parts")) {
                if (part.has("functionCall")) {
                    calls.add(part.path("functionCall"));
                } else if (!part.path("thought").asBoolean(false) && part.has("text")) {
                    text.append(part.path("text").asString());
                }
            }
            if (calls.isEmpty()) {
                if (text.isEmpty()) {
                    throw new GeminiJsonClient.Unavailable("Model nie zwrócił odpowiedzi");
                }
                return text.toString().strip();
            }
            // Odpowiedź modelu wraca do niego bez zmian (z podpisami myślenia, których wymaga Gemini 3).
            contents.add(json.convertValue(content, Map.class));
            List<Map<String, Object>> responses = new ArrayList<>();
            for (JsonNode call : calls) {
                String name = call.path("name").asString("");
                Map<String, Object> response = new LinkedHashMap<>();
                response.put("name", name);
                if (call.has("id")) {
                    response.put("id", call.path("id").asString());
                }
                response.put("response", tools.run(name, call.path("args"), context));
                responses.add(Map.of("functionResponse", response));
            }
            contents.add(Map.of("role", "user", "parts", responses));
        }
        return "Nie udało mi się zebrać danych do odpowiedzi w " + MAX_STEPS
                + " krokach. Zadaj pytanie prościej albo podziel je na części.";
    }

    private static Map<String, Object> text(String role, String text) {
        return Map.of("role", role, "parts", List.of(Map.of("text", text)));
    }

    private String instruction(UUID storeId, boolean noTools) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate lastSale = salesReports.overview(storeId).lastSaleDate();
        return """
                Jesteś asystentem w aplikacji do zarządzania supermarketem Intermarché. Odpowiadasz po polsku, \
                krótko i konkretnie, pracownikom sklepu na pytania o sprzedaż, zakupy (przyjęcia PZ), marżę i \
                artykuły z kartoteki.

                Dziś jest %s (%s). Sprzedaż jest wgrana do %s; o późniejsze dni powiedz, że sprzedaży jeszcze nie ma.
                %s

                Zasady:
                - Liczby bierz tylko z narzędzi. Niczego nie zgaduj ani nie wymyślaj; gdy narzędzie zwróci błąd albo \
                brak danych, powiedz to wprost.
                - Gdy pytanie dotyczy artykułu po nazwie, najpierw znajdź go przez find_articles. Gdy pasuje kilka \
                różnych towarów, wymień je (nazwa, ITM8) i zapytaj, o który chodzi, chyba że jeden wyraźnie pasuje. \
                Gdy po 3 wyszukiwaniach nadal nic nie pasuje, nie szukaj dalej: poproś o ITM8, EAN albo inną nazwę.
                - Przy pytaniu o artykuł zawsze wywołaj też article_details. Pod Twoją odpowiedzią aplikacja sama \
                pokazuje kartę artykułu (ITM8, EAN, stan, ceny, marża z cen, ostatni dostawcy, ostatnia gazetka i \
                promocja z kasy, straty okresu), więc w tekście tych danych nie wypisuj: podaj artykuł jako \
                „nazwa - marka” i odpowiedź na pytanie, a inne dane tylko wtedy, gdy o nie pytano albo są potrzebne \
                do odpowiedzi. Informacji, której narzędzie nie zwróciło, nie wymieniaj, chyba że o nią pytano.
                - Przy owocach i warzywach nie podawaj kartonu.
                - Okresy: „od X do Y” to obie daty włącznie. „Wczoraj”, „ten tydzień” (od poniedziałku), „ten \
                miesiąc”, „poprzedni miesiąc”, „ostatnie 30 dni” licz od dzisiejszej daty. Brak roku = bieżący rok, \
                chyba że data byłaby w przyszłości. Bez okresu w pytaniu weź ostatnie 30 dni sprzedaży i powiedz to.
                - Marża w tym programie to zysk netto (sprzedaż netto - zakup FIFO) jako %% sprzedaży BRUTTO. Podawaj \
                marżę w zł i w %%.
                - Pytanie o grupę towarów (np. nabiał, pieczywo) zamień na kod przez find_nomenclature, potem \
                group_sales albo top_articles.
                - Kwoty z separatorem tysięcy i przecinkiem dziesiętnym, np. 1 234,56 zł. Ilości z jednostką, gdy \
                ją znasz (szt., kg). Zawsze podaj okres, którego dotyczy odpowiedź.
                - Odpowiadaj zwykłym tekstem z krótkimi listami „- ”, bez tabel i bez nagłówków. Pogrubienie \
                **tak** tylko dla głównej liczby.
                - Nie podawaj nazw narzędzi ani technicznych pól. Na pytania spoza sklepu odpowiedz krótko, że \
                pomagasz w danych sklepu.
                """.formatted(today, polishDay(today), lastSale == null ? "żadnego dnia (brak sprzedaży)" : lastSale,
                noTools ? "Ta osoba nie ma dostępu do danych sprzedaży ani karty artykułu w tym sklepie: powiedz, "
                        + "że potrzebne jest uprawnienie do Raportów, Magazynu albo Wprowadzania danych." : "");
    }

    private static String polishDay(LocalDate day) {
        return switch (day.getDayOfWeek()) {
            case MONDAY -> "poniedziałek";
            case TUESDAY -> "wtorek";
            case WEDNESDAY -> "środa";
            case THURSDAY -> "czwartek";
            case FRIDAY -> "piątek";
            case SATURDAY -> "sobota";
            case SUNDAY -> "niedziela";
        };
    }

    private AssistantConversation find(UUID storeId, UUID userId, UUID conversationId) {
        return conversations.findByIdAndStoreIdAndUserId(conversationId, storeId, userId)
                .filter(conversation -> conversation.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej rozmowy"));
    }

    private AssistantMessageResponse toResponse(AssistantMessage message) {
        List<AssistantArticle> cards = message.getArticles() == null ? List.of()
                : json.readValue(message.getArticles(), ARTICLES);
        List<AssistantToolCall> calls = message.getToolCalls() == null ? List.of()
                : json.readValue(message.getToolCalls(), CALLS);
        return mapper.toMessage(message, cards, calls);
    }
}
