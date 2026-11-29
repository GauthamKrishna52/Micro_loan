package com.microloan.Micro_loan.user.repository;

import com.microloan.Micro_loan.user.entity.User;
import java.util.Optional;
import java.util.UUID;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmail(String email);
    Optional<User> findByGoogleSubject(String googleSubject);
    boolean existsByEmail(String email);
    boolean existsByUsernameIgnoreCase(String username);
    List<User> findTop20ByUsernameContainingIgnoreCaseOrEmailContainingIgnoreCaseOrNameContainingIgnoreCaseOrderByUsernameAsc(
            String username, String email, String name);
}
