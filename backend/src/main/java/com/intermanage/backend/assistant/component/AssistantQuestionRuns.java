package com.intermanage.backend.assistant.component;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.intermanage.backend.assistant.dto.AssistantQuestionState;
import com.intermanage.backend.assistant.dto.AssistantQuestionState.Status;
import com.intermanage.backend.assistant.dto.AssistantReply;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.push.service.PushService;

/**
 * Pytania z numerem nadanym przez telefon. Zgaszony ekran zrywa połączenie, a serwer liczy odpowiedź dalej, więc po
 * powrocie telefon pyta tu o wynik. To samo pytanie wysłane drugi raz dołącza do trwającego albo dostaje gotową
 * odpowiedź. Tylko w pamięci: gotowa rozmowa i tak jest w bazie. Koniec pracy zgłasza push; telefon, który ma
 * asystenta na ekranie, sam go nie pokazuje.
 */
@Component
public class AssistantQuestionRuns {

    /** Telefon odłożony na noc dalej znajdzie swoją odpowiedź. */
    private static final Duration KEPT = Duration.ofHours(12);

    /** Tyle pytania mieści się w powiadomieniu. */
    private static final int PUSH_LENGTH = 120;
    private static final String FAILED = "Asystent nie odpowiedział, spróbuj jeszcze raz";

    private final Map<Key, Run> runs = new ConcurrentHashMap<>();
    private final PushService push;

    public AssistantQuestionRuns(PushService push) {
        this.push = push;
    }

    /** Bez {@code requestId} (przeglądarka, starsza aplikacja) zwykłe wykonanie. */
    public AssistantReply run(UUID storeId, UUID userId, UUID requestId, String question, UUID conversationId,
            Supplier<AssistantReply> work) {
        if (requestId == null) {
            return work.get();
        }
        Instant oldest = Instant.now().minus(KEPT);
        runs.values().removeIf(run -> run.startedAt().isBefore(oldest));
        Run mine = new Run(question, conversationId, Instant.now(), new CompletableFuture<>());
        // Nieudane pytanie można wysłać jeszcze raz z tym samym numerem.
        Run run = runs.compute(new Key(storeId, userId, requestId), (key, current) -> current == null
                || current.reply().isCompletedExceptionally() ? mine : current);
        if (run != mine) {
            return joined(run);
        }
        AssistantReply reply;
        try {
            reply = work.get();
        } catch (RuntimeException | Error e) {
            mine.reply().completeExceptionally(e);
            notify(storeId, userId, "Asystent nie odpowiedział", reason(e), conversationId);
            throw e;
        }
        mine.reply().complete(reply);
        notify(storeId, userId, "Asystent odpowiedział", question.isBlank() ? reply.conversation().title() : question,
                reply.conversation().id());
        return reply;
    }

    private void notify(UUID storeId, UUID userId, String title, String text, UUID conversationId) {
        String line = text.strip().replaceAll("\\s+", " ");
        Map<String, String> data = new HashMap<>(Map.of("url", "/assistant", "storeId", storeId.toString()));
        if (conversationId != null) {
            // Nie „conversationId”: po nim telefon poznaje czat.
            data.put("assistantConversationId", conversationId.toString());
        }
        push.notify(List.of(userId), title,
                line.length() <= PUSH_LENGTH ? line : line.substring(0, PUSH_LENGTH - 1) + "…", data);
    }

    private static String reason(Throwable error) {
        return error instanceof ApiException cause ? cause.getMessage() : FAILED;
    }

    /** Pytania osoby w sklepie z ostatnich godzin. */
    public List<AssistantQuestionState> of(UUID storeId, UUID userId) {
        return runs.entrySet().stream()
                .filter(entry -> entry.getKey().storeId().equals(storeId) && entry.getKey().userId().equals(userId))
                .map(entry -> state(entry.getKey().requestId(), entry.getValue()))
                .toList();
    }

    private static AssistantReply joined(Run run) {
        try {
            return run.reply().join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof ApiException cause) {
                throw cause;
            }
            throw e;
        }
    }

    private static AssistantQuestionState state(UUID requestId, Run run) {
        return switch (run.reply().state()) {
            case RUNNING -> new AssistantQuestionState(requestId, Status.RUNNING, run.question(),
                    run.conversationId(), null);
            case SUCCESS -> new AssistantQuestionState(requestId, Status.DONE, run.question(),
                    run.reply().resultNow().conversation().id(), null);
            case FAILED, CANCELLED -> new AssistantQuestionState(requestId, Status.FAILED, run.question(),
                    run.conversationId(), reason(run.reply().exceptionNow()));
        };
    }

    private record Key(UUID storeId, UUID userId, UUID requestId) {
    }

    private record Run(String question, UUID conversationId, Instant startedAt,
            CompletableFuture<AssistantReply> reply) {
    }
}
