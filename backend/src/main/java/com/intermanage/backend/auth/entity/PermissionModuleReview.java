package com.intermanage.backend.auth.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.springframework.data.domain.Persistable;

/**
 * Decyzja właściciela, kto ma nowy moduł: jedna dla wszystkich sklepów. Moduł bez wiersza czeka na uprawnienia, a widzi
 * go tylko właściciel i Aderon.
 */
@Entity
@Table(name = "permission_module_reviews")
public class PermissionModuleReview implements Persistable<PermissionCategory> {

    @Id
    @Enumerated(EnumType.STRING)
    @Column(length = 50)
    private PermissionCategory module;

    /** Moduł ma zostać tylko dla Aderona i właściciela. */
    @Column(name = "admin_only", nullable = false)
    private boolean adminOnly;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decided_by")
    private AppUser decidedBy;

    protected PermissionModuleReview() {
    }

    public PermissionModuleReview(PermissionCategory module, boolean adminOnly, AppUser decidedBy) {
        this.module = module;
        this.adminOnly = adminOnly;
        this.decidedAt = Instant.now();
        this.decidedBy = decidedBy;
    }

    @Override
    public PermissionCategory getId() {
        return module;
    }

    /** Decyzja zapisuje się raz: dwa naraz kończą się konfliktem klucza, nie nadpisaniem. */
    @Override
    public boolean isNew() {
        return true;
    }

    public boolean isAdminOnly() {
        return adminOnly;
    }
}
