package com.erp.fleet.interfaces.rest.controller;

import com.erp.fleet.infrastructure.persistence.entity.CustomerJpaEntity;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataCustomerRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/internal/customers")
public class InternalCustomerController {

    public record CustomerProfileSnapshot(
            UUID customerId,
            UUID userId,
            String firstName,
            String lastName,
            String documentType,
            String documentNumber,
            String phone,
            String profileImageUrl
    ) {}

    public record UpdateImageRequest(@NotBlank String profileImageUrl) {}

    private final SpringDataCustomerRepository customerRepository;

    public InternalCustomerController(SpringDataCustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @GetMapping("/by-user/{userId}")
    public ResponseEntity<CustomerProfileSnapshot> findByUserId(@PathVariable UUID userId) {
        return customerRepository.findFirstByUserId(userId)
                .map(this::toSnapshot)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/by-document")
    public ResponseEntity<CustomerProfileSnapshot> findByDocumentNumber(@RequestParam String documentNumber) {
        return customerRepository.findFirstByDocNumber(documentNumber.trim())
                .map(this::toSnapshot)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/by-user/{userId}/image")
    public ResponseEntity<CustomerProfileSnapshot> updateImage(
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateImageRequest request) {
        return customerRepository.findFirstByUserId(userId)
                .map(entity -> {
                    entity.setProfileImageUrl(request.profileImageUrl().trim());
                    customerRepository.save(entity);
                    return ResponseEntity.ok(toSnapshot(entity));
                })
                .orElse(ResponseEntity.notFound().build());
    }

    private CustomerProfileSnapshot toSnapshot(CustomerJpaEntity c) {
        String full = c.getFullName() != null ? c.getFullName().trim() : "";
        int idx = full.indexOf(' ');
        String first = idx > 0 ? full.substring(0, idx) : full;
        String last = idx > 0 ? full.substring(idx + 1).trim() : "";
        return new CustomerProfileSnapshot(
                c.getId(), c.getUserId(), first, last,
                c.getDocType(), c.getDocNumber(), c.getPhone(), c.getProfileImageUrl());
    }
}
