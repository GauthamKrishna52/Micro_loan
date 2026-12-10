package com.microloan.Micro_loan.notification.repository;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import com.microloan.Micro_loan.notification.entity.PushDevice;

public interface PushDeviceRepository extends JpaRepository<PushDevice, String> {
    List<PushDevice> findByOwnerId(UUID owner);
    void deleteByTokenAndOwnerId(String token, UUID owner);
}
