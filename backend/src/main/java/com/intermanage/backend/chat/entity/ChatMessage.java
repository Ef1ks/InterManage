package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Wiadomość. Treść zmienia tylko autor ({@link #edit}, poprzednia zostaje w {@link ChatMessageEdit}); cofnięcie (dla
 * wszystkich) to znacznik, który da się zdjąć. {@code system}: informacja o zmianie w grupie („Anna dodaje: Jan”).
 * Zapis tylko zmienionych kolumn, żeby cofnięcie nie nadpisało treści zmienionej w tej samej chwili.
 */
@Entity
@DynamicUpdate
@Table(name = "chat_messages")
public class ChatMessage {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false, updatable = false)
    private ChatConversation conversation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "author_id", updatable = false)
    private AppUser author;

    @Column(nullable = false)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "retracted_by")
    private AppUser retractedBy;

    @Column(name = "retracted_at")
    private Instant retractedAt;

    /** Wiadomość, na którą ta odpowiada (z tej samej rozmowy). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reply_to_id", updatable = false)
    private ChatMessage replyTo;

    /** Identyfikator nadany przez nadawcę przed wysłaniem; ponowiona wysyłka z nim nie dubluje wiadomości. */
    @Column(name = "client_id", updatable = false)
    private UUID clientId;

    /** Wysłany kontakt: karta tej osoby z „Napisz” i „Profil”. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "contact_user_id", updatable = false)
    private AppUser contactUser;

    @Column(name = "edited_at")
    private Instant editedAt;

    /** Przekazana dalej z innej rozmowy. */
    @Column(nullable = false, updatable = false)
    private boolean forwarded;

    @Column(nullable = false, updatable = false)
    private boolean system;

    /** Ankieta: {@code true} = kilka odpowiedzi, {@code false} = jedna; puste = zwykła wiadomość. */
    @Column(name = "poll_multiple", updatable = false)
    private Boolean pollMultiple;

    protected ChatMessage() {
    }

    /** {@code storedBody} jest już zaszyfrowana ({@code ChatCrypto.sealText}). */
    public ChatMessage(ChatConversation conversation, AppUser author, String storedBody, ChatMessage replyTo) {
        this.conversation = conversation;
        this.author = author;
        this.body = storedBody;
        this.replyTo = replyTo;
        this.createdAt = Instant.now();
    }

    public ChatMessage withClientId(UUID clientId) {
        this.clientId = clientId;
        return this;
    }

    public ChatMessage withContact(AppUser contactUser) {
        this.contactUser = contactUser;
        return this;
    }

    public ChatMessage asForwarded() {
        this.forwarded = true;
        return this;
    }

    public ChatMessage asSystem() {
        this.system = true;
        return this;
    }

    public ChatMessage asPoll(boolean multiple) {
        this.pollMultiple = multiple;
        return this;
    }

    /** Nowa treść od autora; {@code storedBody} jest już zaszyfrowana. */
    public void edit(String storedBody) {
        this.body = storedBody;
        this.editedAt = Instant.now();
    }

    public Instant getEditedAt() {
        return editedAt;
    }

    public boolean isForwarded() {
        return forwarded;
    }

    public boolean isSystem() {
        return system;
    }

    public boolean isPoll() {
        return pollMultiple != null;
    }

    public Boolean getPollMultiple() {
        return pollMultiple;
    }

    public AppUser getContactUser() {
        return contactUser;
    }

    public UUID getClientId() {
        return clientId;
    }

    public ChatMessage getReplyTo() {
        return replyTo;
    }

    public void retract(AppUser user) {
        retractedAt = Instant.now();
        retractedBy = user;
    }

    public void restore() {
        retractedAt = null;
        retractedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public ChatConversation getConversation() {
        return conversation;
    }

    public AppUser getAuthor() {
        return author;
    }

    /** Treść tak, jak leży w bazie (zaszyfrowana); odczyt przez {@code ChatCrypto.openText}. */
    public String getStoredBody() {
        return body;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public AppUser getRetractedBy() {
        return retractedBy;
    }

    public Instant getRetractedAt() {
        return retractedAt;
    }
}
