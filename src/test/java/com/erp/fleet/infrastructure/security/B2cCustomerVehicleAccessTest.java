package com.erp.fleet.infrastructure.security;

import com.erp.fleet.infrastructure.persistence.entity.CustomerJpaEntity;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataCustomerRepository;
import com.erp.fleet.infrastructure.persistence.repository.SpringDataEmployeeRegistrationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class B2cCustomerVehicleAccessTest {

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void customerCanManageAndViewOwnVehiclesOnly() {
        UUID userId = UUID.randomUUID();
        UUID ownCustomerId = UUID.randomUUID();
        UUID otherCustomerId = UUID.randomUUID();

        SpringDataCustomerRepository customerRepo = mock(SpringDataCustomerRepository.class);
        CustomerJpaEntity ownCustomer = new CustomerJpaEntity();
        ownCustomer.setId(ownCustomerId);
        ownCustomer.setUserId(userId);
        when(customerRepo.findById(ownCustomerId)).thenReturn(Optional.of(ownCustomer));

        CustomerJpaEntity otherCustomer = new CustomerJpaEntity();
        otherCustomer.setId(otherCustomerId);
        otherCustomer.setUserId(UUID.randomUUID());
        when(customerRepo.findById(otherCustomerId)).thenReturn(Optional.of(otherCustomer));

        MultiTenancySecurityService security = new MultiTenancySecurityService(mock(SpringDataEmployeeRegistrationRepository.class));
        security.setCustomerRepository(customerRepo);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        userId.toString(), "n/a", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))
                )
        );

        assertTrue(security.canManageVehicle(ownCustomerId));
        assertTrue(security.canViewCustomerVehicles(ownCustomerId));
        assertFalse(security.canManageVehicle(otherCustomerId));
        assertFalse(security.canViewCustomerVehicles(otherCustomerId));
    }
}
