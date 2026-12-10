package com.microloan.Micro_loan.notification.repository;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import com.microloan.Micro_loan.notification.entity.Notice;

public interface NoticeRepository extends JpaRepository<Notice, UUID> {
    List<Notice> findTop50ByOwnerIdOrderByCreatedAtDesc(UUID owner);
    long countByOwnerIdAndReadAtIsNull(UUID owner);
    Optional<Notice> findByIdAndOwnerId(UUID id, UUID owner);
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("update Notice n set n.readAt = CURRENT_TIMESTAMP where n.ownerId = ?1 and n.readAt is null")
    void markAll(UUID owner);
}
