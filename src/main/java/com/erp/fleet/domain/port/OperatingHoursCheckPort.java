package com.erp.fleet.domain.port;

import java.time.Instant;
import java.util.UUID;

/**
 * Segregated Anti-Corruption Layer (ACL) port to validate branch operating hours in erp-tenant-service.
 */
public interface OperatingHoursCheckPort {

    void assertBranchBelongsToWorkshop(UUID branchId, UUID workshopId);

    void assertBranchOpenForSlot(UUID branchId, Instant scheduledStart, Instant scheduledEnd);
}
