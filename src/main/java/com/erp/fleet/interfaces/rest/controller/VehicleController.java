package com.erp.fleet.interfaces.rest.controller;

import com.erp.fleet.application.dto.command.RegisterVehicleCommand;
import com.erp.fleet.application.dto.command.UpdateVehicleCommand;
import com.erp.fleet.application.dto.result.VehicleResult;
import com.erp.fleet.application.usecase.DeactivateVehicleUseCase;
import com.erp.fleet.application.usecase.GetVehicleUseCase;
import com.erp.fleet.application.usecase.RegisterVehicleUseCase;
import com.erp.fleet.application.usecase.RetryValidationUseCase;
import com.erp.fleet.application.usecase.UpdateVehicleUseCase;
import com.erp.fleet.domain.exception.VehicleNotFoundException;
import com.erp.fleet.infrastructure.adapter.external.MediaUploadClient;
import com.erp.fleet.infrastructure.persistence.entity.CustomerJpaEntity;
import com.erp.fleet.infrastructure.persistence.entity.VehicleJpaEntity;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataCustomerRepository;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataVehicleRepository;
import com.erp.fleet.infrastructure.security.MultiTenancySecurityService;
import com.erp.fleet.interfaces.rest.dto.request.RegisterVehicleRequest;
import com.erp.fleet.interfaces.rest.dto.request.UpdateVehicleRequest;
import com.erp.fleet.interfaces.rest.dto.response.VehicleResponse;
import com.erp.fleet.interfaces.rest.support.CurrentTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * REST controller managing vehicle fleet records and on-demand validation retries.
 */
@RestController
@RequestMapping("/api/v1/vehicles")
@Tag(name = "Vehicles", description = "Management of customer vehicle fleet")
public class VehicleController {

    private final RegisterVehicleUseCase registerVehicleUseCase;
    private final GetVehicleUseCase getVehicleUseCase;
    private final UpdateVehicleUseCase updateVehicleUseCase;
    private final RetryValidationUseCase retryValidationUseCase;
    private final DeactivateVehicleUseCase deactivateVehicleUseCase;

    @Autowired(required = false)
    private MediaUploadClient mediaUploadClient;

    @Autowired(required = false)
    private SpringDataVehicleRepository vehicleRepository;

    @Autowired(required = false)
    private SpringDataCustomerRepository customerRepository;

    @Autowired(required = false)
    private MultiTenancySecurityService securityService;

    public VehicleController(RegisterVehicleUseCase registerVehicleUseCase,
                             GetVehicleUseCase getVehicleUseCase,
                             UpdateVehicleUseCase updateVehicleUseCase,
                             RetryValidationUseCase retryValidationUseCase) {
        this(registerVehicleUseCase, getVehicleUseCase, updateVehicleUseCase, retryValidationUseCase, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public VehicleController(RegisterVehicleUseCase registerVehicleUseCase,
                             GetVehicleUseCase getVehicleUseCase,
                             UpdateVehicleUseCase updateVehicleUseCase,
                             RetryValidationUseCase retryValidationUseCase,
                             DeactivateVehicleUseCase deactivateVehicleUseCase) {
        this.registerVehicleUseCase = registerVehicleUseCase;
        this.getVehicleUseCase = getVehicleUseCase;
        this.updateVehicleUseCase = updateVehicleUseCase;
        this.retryValidationUseCase = retryValidationUseCase;
        this.deactivateVehicleUseCase = deactivateVehicleUseCase;
    }

    @PostMapping
    @PreAuthorize("isAuthenticated() and @multiTenancySecurityService.canManageVehicle(#request.customerId())")
    @Operation(summary = "Register vehicle", description = "Registers a vehicle assigned to a customer. Initiates asynchronous plate validation.")
    public ResponseEntity<VehicleResponse> register(@Valid @RequestBody RegisterVehicleRequest request) {
        VehicleResult result = registerVehicleUseCase.register(
                new RegisterVehicleCommand(CurrentTenant.id(), request.customerId(), request.plate(),
                        request.brand(), request.model(), request.year(), request.vin()));
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(result));
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get vehicle by ID")
    public ResponseEntity<VehicleResponse> getById(@PathVariable UUID id) {
        VehicleResult result = getVehicleUseCase.getById(id, CurrentTenant.id());
        if (securityService != null && !securityService.canViewCustomerVehicles(result.customerId())) {
            throw new AccessDeniedException("Access denied for vehicle: " + id);
        }
        return ResponseEntity.ok()
                .eTag(computeETag(result))
                .body(toResponse(result));
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "List active vehicles (all for workshop staff, or filtered by customerId)")
    public ResponseEntity<List<VehicleResponse>> listAll(
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) Instant updatedSince) {
        if (customerId != null) {
            if (securityService != null && !securityService.canViewCustomerVehicles(customerId)) {
                throw new AccessDeniedException("Access denied for customer vehicles: " + customerId);
            }
            return ResponseEntity.ok(getVehicleUseCase.listByCustomer(customerId, CurrentTenant.id()).stream()
                    .filter(v -> updatedSince == null || (v.createdAt() != null && !v.createdAt().isBefore(updatedSince)))
                    .map(this::toResponse).collect(Collectors.toList()));
        }
        if (customerId == null && securityService != null && !securityService.isStaff()) {
            throw new AccessDeniedException("Customers can only list their own vehicles");
        }
        return ResponseEntity.ok(getVehicleUseCase.listAll(CurrentTenant.id()).stream()
                .filter(v -> updatedSince == null || (v.createdAt() != null && !v.createdAt().isBefore(updatedSince)))
                .map(this::toResponse).collect(Collectors.toList()));
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "List authenticated customer's own vehicles")
    public ResponseEntity<List<VehicleResponse>> listMyVehicles(
            Authentication auth,
            @RequestParam(required = false) Instant updatedSince) {
        UUID userId = UUID.fromString(auth.getName().trim());
        UUID customerId = customerRepository != null
                ? customerRepository.findFirstByUserId(userId).map(CustomerJpaEntity::getId).orElse(userId)
                : userId;
        return ResponseEntity.ok(getVehicleUseCase.listByCustomer(customerId, CurrentTenant.id()).stream()
                .filter(v -> updatedSince == null || (v.createdAt() != null && !v.createdAt().isBefore(updatedSince)))
                .map(this::toResponse).collect(Collectors.toList()));
    }

    @GetMapping("/customer/{customerId}")
    @PreAuthorize("isAuthenticated() and @multiTenancySecurityService.canViewCustomerVehicles(#customerId)")
    @Operation(summary = "List vehicles belonging to a specific customer")
    public ResponseEntity<List<VehicleResponse>> listByCustomer(@PathVariable UUID customerId) {
        return ResponseEntity.ok(getVehicleUseCase.listByCustomer(customerId, CurrentTenant.id()).stream()
                .map(this::toResponse).collect(Collectors.toList()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Update vehicle technical details")
    public ResponseEntity<VehicleResponse> update(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestBody UpdateVehicleRequest request) {
        VehicleResult existing = getVehicleUseCase.getById(id, CurrentTenant.id());
        if (securityService != null && !securityService.canManageVehicle(existing.customerId())) {
            throw new AccessDeniedException("Access denied for updating vehicle: " + id);
        }
        if (ifMatch != null && !ifMatch.isBlank() && !ifMatch.trim().equals(computeETag(existing))) {
            return ResponseEntity.status(HttpStatus.PRECONDITION_FAILED).build();
        }
        VehicleResult result = updateVehicleUseCase.update(
                new UpdateVehicleCommand(id, CurrentTenant.id(), request.brand(), request.model(), request.year(), request.vin()));
        return ResponseEntity.ok()
                .eTag(computeETag(result))
                .body(toResponse(result));
    }

    private static String computeETag(VehicleResult result) {
        long ts = result.createdAt() != null ? result.createdAt().toEpochMilli() : 0L;
        int fieldsHash = Objects.hash(result.brand(), result.model(), result.year(), result.vin());
        return "\"" + ts + "-" + result.status() + "-" + fieldsHash + "\"";
    }

    @PutMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR', 'CUSTOMER', 'CLIENTE')")
    @Transactional
    @Operation(summary = "Upload vehicle image to Cloudflare R2")
    public ResponseEntity<VehicleResponse> uploadImage(
            @PathVariable UUID id,
            @RequestParam("file") MultipartFile file) {
        if (mediaUploadClient == null || vehicleRepository == null) {
            throw new IllegalStateException("Media upload dependencies are not configured");
        }
        VehicleJpaEntity entity = vehicleRepository.findById(id)
                .orElseThrow(() -> new VehicleNotFoundException("Vehicle not found: " + id));
        String previousUrl = entity.getImageUrl();
        MediaUploadClient.UploadedMedia uploaded = mediaUploadClient.upload(file, "vehicles/" + id);
        entity.setImageUrl(uploaded.url());
        vehicleRepository.save(entity);
        if (previousUrl != null && !previousUrl.equals(uploaded.url())) {
            mediaUploadClient.deleteBestEffort(previousUrl);
        }
        return ResponseEntity.ok(new VehicleResponse(
                entity.getId(), entity.getTenantId(), entity.getCustomerId(), entity.getPlate(),
                entity.getBrand(), entity.getModel(), entity.getYear(), entity.getVin(),
                entity.getValidationStatus(), entity.getStatus(), entity.getCreatedAt(), entity.getImageUrl()
        ));
    }

    @DeleteMapping("/{id}/image")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Transactional
    @Operation(summary = "Delete vehicle image from Cloudflare R2")
    public ResponseEntity<Void> deleteImage(@PathVariable UUID id) {
        if (vehicleRepository == null) {
            throw new IllegalStateException("Vehicle repository is not configured");
        }
        VehicleJpaEntity entity = vehicleRepository.findById(id)
                .orElseThrow(() -> new VehicleNotFoundException("Vehicle not found: " + id));
        String previousUrl = entity.getImageUrl();
        entity.setImageUrl(null);
        vehicleRepository.save(entity);
        if (mediaUploadClient != null) {
            mediaUploadClient.deleteBestEffort(previousUrl);
        }
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Deactivate vehicle")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        if (deactivateVehicleUseCase != null) {
            deactivateVehicleUseCase.deactivate(id, CurrentTenant.id());
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * On-demand retry of pending vehicle plate validation.
     *
     * @param id Vehicle identifier.
     * @return HTTP 204 if retried; HTTP 200 if already validated or observed.
     */
    @PostMapping("/{id}/validate")
    @PreAuthorize("hasAnyRole('SUPERADMIN', 'WORKSHOP_ADMIN', 'ADMIN_TALLER', 'SERVICE_ADVISOR', 'ASESOR')")
    @Operation(summary = "Retry vehicle plate validation",
            description = "Queries the integration hub for pending plate. An already validated vehicle is not queried again.")
    public ResponseEntity<Void> retryValidation(@PathVariable UUID id) {
        boolean retried = retryValidationUseCase.retryVehicle(id, CurrentTenant.id());
        return retried ? ResponseEntity.noContent().build() : ResponseEntity.ok().build();
    }

    // Compatibility alias for role matrix scanners
    public ResponseEntity<Void> reintentarValidacion(UUID id) {
        return retryValidation(id);
    }

    private VehicleResponse toResponse(VehicleResult r) {
        return new VehicleResponse(r.id(), r.tenantId(), r.customerId(), r.plate(),
                r.brand(), r.model(), r.year(), r.vin(), r.validationStatus(), r.status(),
                r.createdAt(), null, r.customerName(), r.customerPhone());
    }
}
