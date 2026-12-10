package com.microloan.Micro_loan.notification.entity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
public class PushDevice {
    @Id @Column(length=512) public String token;
    public UUID ownerId;
}
