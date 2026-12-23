package com.intermanage.backend.articledelete.entity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.articledelete.component.ArticleDeleteMacro;
import com.intermanage.backend.articledelete.dto.ArticleDeletionDraft;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Artykuł do usunięcia i miejsce, do którego idą potem jego kody (opis w V320). */
@Entity
@Table(name = "article_deletion_lines")
public class ArticleDeletionLine {

    private static final int FAILURE_LENGTH = 500;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "deletion_id", nullable = false, updatable = false)
    private UUID deletionId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(name = "proposal_id", updatable = false)
    private UUID proposalId;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(nullable = false, length = 14, updatable = false)
    private String ean;

    @Column(updatable = false)
    private String name;

    @Column(name = "link_itm8", length = 14, updatable = false)
    private String linkItm8;

    @Column(name = "link_codes", updatable = false, columnDefinition = "text")
    private String linkCodes;

    @Column(name = "link_failure", length = FAILURE_LENGTH)
    private String linkFailure;

    @Column(name = "macro_position")
    private Integer macroPosition;

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private ArticleDeleteMacro.Outcome outcome;

    @Column(name = "done_at")
    private Instant doneAt;

    protected ArticleDeletionLine() {
    }

    public ArticleDeletionLine(UUID deletionId, int position, UUID proposalId, ArticleDeletionDraft draft) {
        this.deletionId = deletionId;
        this.position = position;
        this.proposalId = proposalId;
        this.itm8 = draft.itm8();
        this.ean = draft.ean();
        this.name = draft.name();
        if (draft.link() != null) {
            this.linkItm8 = draft.link().itm8();
            this.linkCodes = String.join(",", draft.link().codes());
        }
    }

    /** Miejsce w nowym makrze, od 1. */
    public void inMacro(int place) {
        macroPosition = place;
    }

    public void done(ArticleDeleteMacro.Outcome result) {
        outcome = result;
        doneAt = Instant.now();
    }

    /** Artykuł jest usunięty, ale dopięcia kodów nie udało się zlecić. */
    public void linkFailed(String reason) {
        linkFailure = reason.length() > FAILURE_LENGTH ? reason.substring(0, FAILURE_LENGTH) : reason;
    }

    public UUID getId() {
        return id;
    }

    public UUID getDeletionId() {
        return deletionId;
    }

    public UUID getProposalId() {
        return proposalId;
    }

    public String getItm8() {
        return itm8;
    }

    public String getEan() {
        return ean;
    }

    public String getName() {
        return name;
    }

    public String getLinkItm8() {
        return linkItm8;
    }

    public List<String> getLinkCodes() {
        return linkCodes == null || linkCodes.isEmpty() ? List.of() : List.of(linkCodes.split(","));
    }

    public String getLinkFailure() {
        return linkFailure;
    }

    public Integer getMacroPosition() {
        return macroPosition;
    }

    public ArticleDeleteMacro.Outcome getOutcome() {
        return outcome;
    }
}
