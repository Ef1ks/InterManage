package com.intermanage.backend.staff.dto;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Zespół sklepu w tej chwili, działami w kolejności drzewa. {@code hours}: godziny zmian i odbić są tylko dla osób z
 * dostępem do Czasu pracy, inni widzą sam stan. {@code pendingOffers}: schematy zespołu czekające na przyjęcie.
 */
public record TeamNowResponse(LocalDateTime at, boolean hours, boolean canSetLeaders, int pendingOffers,
        List<Department> departments) {

    /** {@code onDashboard}: lider jest na pulpicie. Lider i zastępca mogą pracować w innym dziale. */
    public record Department(UUID id, String name, int depth, boolean onDashboard, Person leader, Person deputy,
            List<Person> people) {
    }

    /** PRESENT = odbita karta, EXPECTED = ma zmianę i nie odbił karty, ABSENT = nie ma go teraz. */
    public enum State {
        PRESENT, EXPECTED, ABSENT
    }

    /**
     * {@code userId}: konto do rozmowy w czacie (puste = bez konta), {@code otherStore}: numer sklepu osoby, która
     * przyszła na zmianę z innego sklepu firmy.
     */
    public record Person(UUID employeeId, UUID userId, String name, String avatarUrl, String position, String phone,
            State state, LocalTime start, LocalTime end, LocalDateTime since, String otherStore) {
    }
}
