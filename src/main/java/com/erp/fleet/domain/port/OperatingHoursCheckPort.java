package com.erp.fleet.domain.port;

import java.time.Instant;
import java.util.UUID;

/**
 * Segregated Anti-Corruption Layer (ACL) port to validate branch operating hours in erp-tenant-service.
 */
public interface OperatingHoursCheckPort {

    void assertBranchOpenForSlot(UUID branchId, Instant scheduledStart, Instant scheduledEnd);
}
