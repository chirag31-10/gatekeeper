package com.chirag.gatekeeper.management.repository;

import com.chirag.gatekeeper.management.entity.ManagementUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ManagementUserRepository extends JpaRepository<ManagementUser, Long> {

    Optional<ManagementUser> findByUsernameIgnoreCase(String username);

    Optional<ManagementUser> findByOrganizationId(Long organizationId);

    boolean existsByUsernameIgnoreCase(String username);

}