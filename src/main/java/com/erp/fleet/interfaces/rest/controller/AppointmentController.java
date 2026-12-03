package com.erp.fleet.interfaces.rest.controller;

import com.erp.fleet.application.dto.command.RescheduleAppointmentCommand;
import com.erp.fleet.application.dto.command.ScheduleAppointmentCommand;
import com.erp.fleet.application.dto.result.AppointmentResult;
import com.erp.fleet.application.usecase.ManageAppointmentUseCase;
import com.erp.fleet.application.usecase.ScheduleAppointmentUseCase;
import com.erp.fleet.infrastructure.persistence.entity.CustomerJpaEntity;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataCustomerRepository;
import com.erp.fleet.infrastructure.security.MultiTenancySecurityService;
import com.erp.fleet.interfaces.rest.dto.request.CancelAppointmentRequest;
import com.erp.fleet.interfaces.rest.dto.request.CreateAppointmentRequest;
import com.erp.fleet.interfaces.rest.dto.request.CreateAlertAppointmentRequest;
import com.erp.fleet.interfaces.rest.dto.request.UpdateAppointmentRequest;
import com.erp.fleet.interfaces.rest.dto.response.AppointmentResponse;
import com.erp.fleet.interfaces.rest.support.CurrentTenant;
import com.erp.fleet.domain.model.AppointmentResources;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/appointments")
@Validated
@Tag(name = "Appointments", description = "Management of workshop vehicle appointments and check-in")
public class AppointmentController {

    private final ScheduleAppointmentUseCase scheduleAppointmentUseCase;
    private final ManageAppointmentUseCase manageAppointmentUseCase;

    @Autowired(required = false)
    private MultiTenancySecurityService securityService;

    @Autowired(required = false)
    private SpringDataCustomerRepository customerRepository;

    public AppointmentController(ScheduleAppointmentUseCase scheduleAppointmentUseCase,
                                 ManageAppointmentUseCase manageAppointmentUseCase) {
        this.scheduleAppointmentUseCase = scheduleAppointmentUseCase;
        this.manageAppointmentUseCase = manageAppointmentUseCase;
    }

    @PostMapping
    @PreAuthorize("isAuthenticated() and @multiTenancySecurityService.canCreateAppointment(#request.branchId(), #request.customerId())")
    @Operation(summary = "Schedule appointment", description = "Books a new workshop appointment for customer and vehicle")
    public ResponseEntity<AppointmentResponse> schedule(@Valid @RequestBody CreateAppointmentRequest request) {
        ScheduleAppointmentCommand command = new ScheduleAppointmentCommand(
                CurrentTenant.id(),
                request.branchId(),
                request.customerId(),
                request.vehicleId(),
                request.scheduledStart(),
                request.scheduledEnd(),
                request.notes()
        );
        AppointmentResult result = scheduleAppointmentUseCase.schedule(command);
        return ResponseEntity.status(HttpStatus.CREATED).body(AppointmentResponse.from(result));
    }

    @PutMapping("/from-alerts/{alertId}")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR') "
            + "and @multiTenancySecurityService.isAuthorizedForBranch(#request.branchId())")
    @Operation(summary = "Schedule or retrieve the appointment for an alert")
    public ResponseEntity<AppointmentResponse> scheduleFromAlert(
            @PathVariable UUID alertId, @Valid @RequestBody CreateAlertAppointmentRequest request) {
        ScheduleAppointmentCommand command = new ScheduleAppointmentCommand(
                CurrentTenant.id(), request.branchId(), null, request.vehicleId(),
                request.scheduledStart(), request.scheduledEnd(), request.notes(), alertId,
                AppointmentResources.from(request.bayNumber(), request.technicianId())
        );
        return ResponseEntity.ok(AppointmentResponse.from(scheduleAppointmentUseCase.schedule(command)));
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    @Operation(summary = "List appointments", description = "Lists workshop appointments filtered by branch, customer, vehicle, or status")
    public ResponseEntity<List<AppointmentResponse>> list(
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) UUID vehicleId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Instant updatedSince
    ) {
        if (branchId == null && customerId == null && vehicleId == null) {
            throw new IllegalArgumentException("At least one filter (branchId, customerId, or vehicleId) is required");
        }
        if (securityService != null) {
            if (branchId != null && !securityService.isAuthorizedForBranch(branchId)) {
                throw new AccessDeniedException("Access denied for branch: " + branchId);
            }
            if (branchId == null && customerId != null && !securityService.isAuthorizedForOwnCustomer(customerId)) {
                throw new AccessDeniedException("Access denied for customer: " + customerId);
            }
        }
        List<AppointmentResult> results = manageAppointmentUseCase.list(
                CurrentTenant.id(), branchId, customerId, vehicleId, status
        );
        return ResponseEntity.ok(results.stream()
                .filter(a -> updatedSince == null || !lastUpdatedAt(a).isBefore(updatedSince))
                .map(AppointmentResponse::from).toList());
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    @Operation(summary = "List authenticated customer's own appointments")
    public ResponseEntity<List<AppointmentResponse>> listMyAppointments(
            Authentication auth,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Instant updatedSince) {
        if (auth == null || auth.getName() == null) {
            return ResponseEntity.ok(List.of());
        }
        UUID userId;
        try {
            userId = UUID.fromString(auth.getName().trim());
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.ok(List.of());
        }
        UUID customerId = customerRepository != null
                ? customerRepository.findFirstByUserId(userId).map(CustomerJpaEntity::getId).orElse(userId)
                : userId;
        List<AppointmentResult> results = manageAppointmentUseCase.list(
                CurrentTenant.id(), null, customerId, null, status
        );
        return ResponseEntity.ok(results.stream()
                .filter(a -> updatedSince == null || !lastUpdatedAt(a).isBefore(updatedSince))
                .map(AppointmentResponse::from).toList());
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    @Operation(summary = "Get appointment by ID")
    public ResponseEntity<AppointmentResponse> getById(@PathVariable UUID id) {
        AppointmentResult result = manageAppointmentUseCase.getById(id, CurrentTenant.id());
        if (securityService != null
                && !securityService.isAuthorizedForBranch(result.branchId())
                && !securityService.isAuthorizedForOwnCustomer(result.customerId())) {
            throw new AccessDeniedException("Access denied for appointment: " + id);
        }
        return ResponseEntity.ok()
                .eTag(computeETag(result))
                .body(AppointmentResponse.from(result));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Reschedule appointment")
    public ResponseEntity<AppointmentResponse> reschedule(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateAppointmentRequest request
    ) {
        if (ifMatch != null && !ifMatch.isBlank()) {
            AppointmentResult existing = manageAppointmentUseCase.getById(id, CurrentTenant.id());
            if (!ifMatch.trim().equals(computeETag(existing))) {
                return ResponseEntity.status(HttpStatus.PRECONDITION_FAILED).build();
            }
        }
        RescheduleAppointmentCommand command = new RescheduleAppointmentCommand(
                id,
                CurrentTenant.id(),
                request.branchId(),
                request.scheduledStart(),
                request.scheduledEnd(),
                request.notes()
        );
        AppointmentResult result = manageAppointmentUseCase.reschedule(command);
        return ResponseEntity.ok()
                .eTag(computeETag(result))
                .body(AppointmentResponse.from(result));
    }

    private static Instant lastUpdatedAt(AppointmentResult result) {
        if (result.updatedAt() != null) {
            return result.updatedAt();
        }
        return result.createdAt() != null ? result.createdAt() : Instant.EPOCH;
    }

    private static String computeETag(AppointmentResult result) {
        return "\"" + lastUpdatedAt(result).toEpochMilli() + "-" + result.status() + "\"";
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Confirm scheduled appointment")
    public ResponseEntity<AppointmentResponse> confirm(@PathVariable UUID id) {
        AppointmentResult result = manageAppointmentUseCase.confirm(id, CurrentTenant.id());
        return ResponseEntity.ok(AppointmentResponse.from(result));
    }

    @PostMapping("/{id}/check-in")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Check in vehicle at workshop arrival")
    public ResponseEntity<AppointmentResponse> checkIn(@PathVariable UUID id) {
        AppointmentResult result = manageAppointmentUseCase.checkIn(id, CurrentTenant.id());
        return ResponseEntity.ok(AppointmentResponse.from(result));
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Complete appointment after service delivery")
    public ResponseEntity<AppointmentResponse> complete(@PathVariable UUID id) {
        AppointmentResult result = manageAppointmentUseCase.complete(id, CurrentTenant.id());
        return ResponseEntity.ok(AppointmentResponse.from(result));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Cancel appointment with reason")
    public ResponseEntity<AppointmentResponse> cancel(
            @PathVariable UUID id,
            @RequestBody(required = false) CancelAppointmentRequest request
    ) {
        String reason = request != null ? request.reason() : null;
        AppointmentResult result = manageAppointmentUseCase.cancel(id, CurrentTenant.id(), reason);
        return ResponseEntity.ok(AppointmentResponse.from(result));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Cancel appointment by DELETE", description = "Cancels active appointment and frees up slot")
    public ResponseEntity<Void> cancelByDelete(@PathVariable UUID id) {
        manageAppointmentUseCase.cancel(id, CurrentTenant.id(), "Cancelled via REST DELETE");
        return ResponseEntity.noContent().build();
    }
}
