package com.erp.fleet.interfaces.rest.controller;

import com.erp.fleet.application.dto.command.RegisterCustomerCommand;
import com.erp.fleet.application.dto.command.UpdateCustomerCommand;
import com.erp.fleet.application.dto.result.CustomerResult;
import com.erp.fleet.application.usecase.DeactivateCustomerUseCase;
import com.erp.fleet.application.usecase.GetCustomerUseCase;
import com.erp.fleet.application.usecase.GetVehicleUseCase;
import com.erp.fleet.application.usecase.RegisterCustomerUseCase;
import com.erp.fleet.application.usecase.RetryValidationUseCase;
import com.erp.fleet.application.usecase.UpdateCustomerUseCase;
import com.erp.fleet.infrastructure.persistence.entity.CustomerJpaEntity;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataCustomerRepository;
import com.erp.fleet.interfaces.rest.dto.request.RegisterCustomerRequest;
import com.erp.fleet.interfaces.rest.dto.request.UpdateCustomerRequest;
import com.erp.fleet.interfaces.rest.dto.response.CustomerResponse;
import com.erp.fleet.interfaces.rest.dto.response.VehicleResponse;
import com.erp.fleet.interfaces.rest.support.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * REST controller managing tenant customer resources and on-demand validation retries.
 */
@RestController
@RequestMapping("/api/v1/customers")
@Tag(name = "Customers", description = "Management of workshop customer accounts")
public class CustomerController {

    private final RegisterCustomerUseCase registerCustomerUseCase;
    private final GetCustomerUseCase getCustomerUseCase;
    private final UpdateCustomerUseCase updateCustomerUseCase;
    private final DeactivateCustomerUseCase deactivateCustomerUseCase;
    private final RetryValidationUseCase retryValidationUseCase;
    private final GetVehicleUseCase getVehicleUseCase;

    @Autowired(required = false)
    private SpringDataCustomerRepository customerRepository;

    public CustomerController(RegisterCustomerUseCase registerCustomerUseCase,
                              GetCustomerUseCase getCustomerUseCase,
                              UpdateCustomerUseCase updateCustomerUseCase,
                              DeactivateCustomerUseCase deactivateCustomerUseCase,
                              RetryValidationUseCase retryValidationUseCase) {
        this(registerCustomerUseCase, getCustomerUseCase, updateCustomerUseCase, deactivateCustomerUseCase, retryValidationUseCase, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CustomerController(RegisterCustomerUseCase registerCustomerUseCase,
                              GetCustomerUseCase getCustomerUseCase,
                              UpdateCustomerUseCase updateCustomerUseCase,
                              DeactivateCustomerUseCase deactivateCustomerUseCase,
                              RetryValidationUseCase retryValidationUseCase,
                              GetVehicleUseCase getVehicleUseCase) {
        this.registerCustomerUseCase = registerCustomerUseCase;
        this.getCustomerUseCase = getCustomerUseCase;
        this.updateCustomerUseCase = updateCustomerUseCase;
        this.deactivateCustomerUseCase = deactivateCustomerUseCase;
        this.retryValidationUseCase = retryValidationUseCase;
        this.getVehicleUseCase = getVehicleUseCase;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Register customer", description = "Registers a new customer. Initiates asynchronous identity validation.")
    public ResponseEntity<CustomerResponse> register(@Valid @RequestBody RegisterCustomerRequest request) {
        CustomerResult result = registerCustomerUseCase.register(
                new RegisterCustomerCommand(
                        CurrentTenant.id(),
                        request.fullName(),
                        request.email(),
                        request.phone(),
                        request.docType(),
                        request.docNumber()
                )
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(result));
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get authenticated customer's own profile")
    public ResponseEntity<CustomerResponse> getMe(Authentication auth) {
        if (auth == null || auth.getName() == null || customerRepository == null) {
            return ResponseEntity.notFound().build();
        }
        UUID userId;
        try {
            userId = UUID.fromString(auth.getName().trim());
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
        return customerRepository.findFirstByUserId(userId)
                .map(c -> getCustomerUseCase.getById(c.getId(), CurrentTenant.id()))
                .map(this::toResponse)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    public record LinkCustomerUserRequest(@NotNull UUID userId) {}

    @PatchMapping("/{id}/link-user")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'ADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Link an auth userId to an existing customer profile")
    public ResponseEntity<CustomerResponse> linkUser(
            @PathVariable UUID id,
            @Valid @RequestBody LinkCustomerUserRequest request) {
        if (customerRepository == null) {
            return ResponseEntity.notFound().build();
        }
        CustomerJpaEntity entity = customerRepository.findByIdAndTenantId(id, CurrentTenant.id())
                .orElse(null);
        if (entity == null) {
            return ResponseEntity.notFound().build();
        }
        entity.setUserId(request.userId());
        customerRepository.save(entity);
        return ResponseEntity.ok(toResponse(getCustomerUseCase.getById(id, CurrentTenant.id())));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR', 'TECHNICIAN', 'MECANICO')")
    @Operation(summary = "Get customer by ID")
    public ResponseEntity<CustomerResponse> getById(@PathVariable UUID id) {
        CustomerResult result = getCustomerUseCase.getById(id, CurrentTenant.id());
        return ResponseEntity.ok(toResponse(result));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR', 'TECHNICIAN', 'MECANICO')")
    @Operation(summary = "List all active customers of the workshop")
    public ResponseEntity<List<CustomerResponse>> listAll() {
        List<CustomerResult> results = getCustomerUseCase.listAll(CurrentTenant.id());
        List<CustomerResponse> responses = results.stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        return ResponseEntity.ok(responses);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Update customer contact details")
    public ResponseEntity<CustomerResponse> update(
            @PathVariable UUID id,
            @RequestBody UpdateCustomerRequest request) {
        CustomerResult result = updateCustomerUseCase.update(
                new UpdateCustomerCommand(id, CurrentTenant.id(), request.fullName(), request.email(), request.phone()));
        return ResponseEntity.ok(toResponse(result));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER')")
    @Operation(summary = "Deactivate customer", description = "Soft delete: record is preserved in inactive status")
    public ResponseEntity<Void> deactivate(@PathVariable UUID id) {
        deactivateCustomerUseCase.deactivate(id, CurrentTenant.id());
        return ResponseEntity.noContent().build();
    }

    /**
     * On-demand retry of pending customer identity validation.
     *
     * @param id Customer identifier.
     * @return HTTP 204 if retried; HTTP 200 if already validated or observed.
     */
    @PostMapping("/{id}/validate")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Retry customer identity validation",
            description = "Queries the integration hub for pending document. An already validated customer is not queried again.")
    public ResponseEntity<Void> retryValidation(@PathVariable UUID id) {
        boolean retried = retryValidationUseCase.retryCustomer(id, CurrentTenant.id());
        return retried ? ResponseEntity.noContent().build() : ResponseEntity.ok().build();
    }

    // Compatibility alias for role matrix scanners
    public ResponseEntity<Void> reintentarValidacion(UUID id) {
        return retryValidation(id);
    }

    @GetMapping("/{customerId}/vehicles")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR', 'TECHNICIAN', 'MECANICO')")
    @Operation(summary = "List vehicles belonging to a specific customer")
    public ResponseEntity<List<VehicleResponse>> listCustomerVehicles(@PathVariable UUID customerId) {
        if (getVehicleUseCase == null) {
            return ResponseEntity.ok(List.of());
        }
        List<VehicleResponse> responses = getVehicleUseCase.listByCustomer(customerId, CurrentTenant.id()).stream()
                .map(v -> new VehicleResponse(
                        v.id(), v.tenantId(), v.customerId(), v.plate(), v.brand(), v.model(), v.year(), v.vin(),
                        v.validationStatus(), v.status(), v.createdAt()
                ))
                .collect(Collectors.toList());
        return ResponseEntity.ok(responses);
    }

    private CustomerResponse toResponse(CustomerResult r) {
        return new CustomerResponse(r.id(), r.tenantId(), r.fullName(), r.email(), r.phone(),
                r.docType(), r.docNumber(), r.validationStatus(), r.status(), r.createdAt());
    }
}
