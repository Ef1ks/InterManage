package com.intermanage.backend.staff.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.staff.entity.StaffScheduleVersion;

public interface StaffScheduleVersionRepository extends JpaRepository<StaffScheduleVersion, UUID> {

    @EntityGraph(attributePaths = "publishedBy")
    @Query("select v from StaffScheduleVersion v where v.schedule.id = :scheduleId order by v.number")
    List<StaffScheduleVersion> findOfSchedule(UUID scheduleId);

    /** Miesiące, na które obecny dział pracownika ma w jego sklepie opublikowany grafik. */
    @Query("""
            select distinct v.schedule.month from StaffScheduleVersion v, StaffEmployee e
            where e.id in :employeeIds and e.endedAt is null and v.schedule.store = e.store
                and v.schedule.department = e.position.department and v.schedule.month between :from and :to""")
    List<LocalDate> findPublishedMonths(Collection<UUID> employeeIds, LocalDate from, LocalDate to);
}
