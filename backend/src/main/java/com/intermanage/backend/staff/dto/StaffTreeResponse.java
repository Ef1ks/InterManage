package com.intermanage.backend.staff.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.staff.component.TeamTree;

/**
 * Drzewo zespołu sklepu: węzły (kolejność rodzeństwa = kolejność na liście), pracownicy sklepu do wyboru i propozycje
 * schematu. {@code loweredPositions}: stanowiska, które przy przyjęciu schematu dostały najniższą rangę, bo rangi ze
 * schematu sklep nie ma albo przyjmujący nie może jej nadać.
 */
public record StaffTreeResponse(UUID versionId, List<Node> nodes, List<Person> people, boolean canEdit,
        boolean canSend, boolean canAccept, List<Offer> incoming, List<Offer> outgoing,
        List<String> loweredPositions) {

    public record Node(TeamTree.Kind kind, UUID id, UUID parentId, String name, UUID leaderId, UUID deputyId,
            boolean pinned) {
    }

    public record Person(UUID id, String name, UUID positionId, String positionName) {
    }

    /** {@code storeNumber}, {@code storeName}: drugi sklep; {@code departments}: nazwy działów schematu. */
    public record Offer(UUID id, UUID storeId, String storeNumber, String storeName, List<String> departments,
            int positions, Instant createdAt, String createdBy) {
    }
}
