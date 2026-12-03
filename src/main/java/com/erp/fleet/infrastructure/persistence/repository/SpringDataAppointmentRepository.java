package com.erp.fleet.infrastructure.persistence.repository;

import com.erp.fleet.infrastructure.persistence.entity.AppointmentJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SpringDataAppointmentRepository extends JpaRepository<AppointmentJpaEntity, UUID> {
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:scheduleKey, 0))", nativeQuery = true)
    int lockSchedule(@Param("scheduleKey") String scheduleKey);

    Optional<AppointmentJpaEntity> findByIdAndTenantId(UUID id, UUID tenantId);

    @Query("""
        SELECT COUNT(a) > 0 FROM AppointmentJpaEntity a
        WHERE a.tenantId = :tenantId
          AND a.vehicleId = :vehicleId
          AND a.status IN ('SCHEDULED', 'CONFIRMED', 'IN_PROGRESS')
          AND a.id IS DISTINCT FROM :excludeId
          AND a.scheduledStart < :end
          AND a.scheduledEnd > :start
    """)
    boolean hasOverlappingAppointment(
            @Param("tenantId") UUID tenantId,
            @Param("vehicleId") UUID vehicleId,
            @Param("start") Instant start,
            @Param("end") Instant end,
            @Param("excludeId") UUID excludeId
    );

    List<AppointmentJpaEntity> findByTenantIdOrderByScheduledStartAsc(UUID tenantId);

    @Query("""
        SELECT COUNT(a) > 0 FROM AppointmentJpaEntity a
        WHERE a.tenantId = :tenantId
          AND ((a.branchId = :branchId AND a.bayNumber = :bayNumber) OR a.technicianId = :technicianId)
          AND a.status IN ('SCHEDULED', 'CONFIRMED', 'IN_PROGRESS')
          AND a.id IS DISTINCT FROM :excludeId
          AND a.scheduledStart < :end
          AND a.scheduledEnd > :start
    """)
    boolean hasOverlappingResources(
            @Param("tenantId") UUID tenantId,
            @Param("branchId") UUID branchId,
            @Param("bayNumber") int bayNumber,
            @Param("technicianId") UUID technicianId,
            @Param("start") Instant start,
            @Param("end") Instant end,
            @Param("excludeId") UUID excludeId
    );

}
