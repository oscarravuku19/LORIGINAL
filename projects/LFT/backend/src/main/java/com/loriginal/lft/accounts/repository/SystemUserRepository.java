
package com.loriginal.lft.accounts.repository;

import com.loriginal.lft.accounts.entity.SystemUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SystemUserRepository extends JpaRepository<SystemUser, UUID> {

    Optional<SystemUser> findByEmail(String email);

    boolean existsByEmail(String email);
}
