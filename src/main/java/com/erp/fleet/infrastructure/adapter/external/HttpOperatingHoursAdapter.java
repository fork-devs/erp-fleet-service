package com.erp.fleet.infrastructure.adapter.external;

import com.erp.fleet.domain.port.OperatingHoursCheckPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;

@Component
public class HttpOperatingHoursAdapter implements OperatingHoursCheckPort {

    private static final Logger log = LoggerFactory.getLogger(HttpOperatingHoursAdapter.class);
    private static final ZoneId LIMA_ZONE = ZoneId.of("America/Lima");

    public record BranchAvailabilityResponse(
            UUID branchId,
            LocalDate date,
            boolean open,
            LocalTime openTime,
            LocalTime closeTime,
            String source,
            String reason
    ) {}

    public record BranchSummaryPayload(UUID id, UUID workshopId) {}

    private final RestClient restClient;

    public HttpOperatingHoursAdapter(@Value("${erp.tenant.url:http://erp-tenant-service:8082}") String tenantUrl) {
        this.restClient = RestClient.builder().baseUrl(tenantUrl).build();
    }

    @Override
    public void assertBranchBelongsToWorkshop(UUID branchId, UUID workshopId) {
        BranchSummaryPayload branch;
        try {
            branch = restClient.get()
                    .uri("/api/v1/branches/{branchId}", branchId)
                    .retrieve()
                    .body(BranchSummaryPayload.class);
        } catch (org.springframework.web.client.HttpClientErrorException.NotFound nf) {
            throw new IllegalArgumentException("Branch not found: " + branchId);
        } catch (Exception ex) {
            log.debug("Branch ownership check skipped for branch {} (tenant service unreachable): {}", branchId, ex.getMessage());
            return;
        }
        if (branch != null && branch.workshopId() != null && !branch.workshopId().equals(workshopId)) {
            throw new IllegalArgumentException("Branch " + branchId + " does not belong to workshop " + workshopId);
        }
    }

    @Override
    public void assertBranchOpenForSlot(UUID branchId, Instant scheduledStart, Instant scheduledEnd) {
        LocalDate date = scheduledStart.atZone(LIMA_ZONE).toLocalDate();
        BranchAvailabilityResponse availability;
        try {
            availability = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/api/v1/branches/{branchId}/availability")
                            .queryParam("date", date.toString()).build(branchId))
                    .retrieve()
                    .body(BranchAvailabilityResponse.class);
        } catch (Exception ex) {
            log.debug("Operating hours check skipped for branch {} (tenant service unreachable): {}", branchId, ex.getMessage());
            return;
        }
        if (availability == null) {
            return;
        }
        if (!availability.open()) {
            throw new IllegalArgumentException("Branch is closed on " + date + (availability.reason() != null ? ": " + availability.reason() : ""));
        }
        if (availability.openTime() != null && availability.closeTime() != null) {
            LocalTime startTime = scheduledStart.atZone(LIMA_ZONE).toLocalTime();
            LocalTime endTime = scheduledEnd.atZone(LIMA_ZONE).toLocalTime();
            if (startTime.isBefore(availability.openTime()) || endTime.isAfter(availability.closeTime())) {
                throw new IllegalArgumentException(
                        "Appointment time must fall within branch operating hours (" + availability.openTime() + " - " + availability.closeTime() + ")");
            }
        }
    }
}
