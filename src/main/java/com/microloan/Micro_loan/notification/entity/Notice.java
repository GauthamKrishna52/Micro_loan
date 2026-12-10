package com.microloan.Micro_loan.notification.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="app_notice", indexes=@Index(columnList="owner_id,created_at"))
public class Notice {
    @Id @GeneratedValue public UUID id;
    @Column(name="owner_id", nullable=false) public UUID ownerId;
    public UUID referenceId;
    public String destination;
    @Column(length=600) public String message;
    @Column(name="created_at") public Instant createdAt = Instant.now();
    public Instant readAt;
}
