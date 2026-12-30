package com.intermanage.backend.staff.dto;

import java.util.List;
import java.util.UUID;

import com.intermanage.backend.staff.component.TeamTree;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Cały układ po zmianie; {@code versionId}: układ, na którym ją zrobiono ({@code null} = jeszcze nie zapisany). */
public record StaffTreeRequest(UUID versionId, @NotNull @Size(max = 2000) List<@Valid @NotNull Node> nodes) {

    public record Node(@NotNull TeamTree.Kind kind, @NotNull UUID id, UUID parentId, UUID leaderId, UUID deputyId,
            boolean pinned) {
    }
}
