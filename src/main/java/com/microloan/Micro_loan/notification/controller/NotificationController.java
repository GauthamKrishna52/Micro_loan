package com.microloan.Micro_loan.notification.controller;

import com.microloan.Micro_loan.notification.dto.*;
import com.microloan.Micro_loan.notification.entity.*;
import com.microloan.Micro_loan.notification.repository.*;
import com.microloan.Micro_loan.user.service.UserService;
import jakarta.validation.Valid;
import java.security.Principal;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/notifications")
@Transactional
public class NotificationController {
    private final UserService users;
    private final NoticeRepository notices;
    private final PushDeviceRepository devices;

    public NotificationController(UserService users, NoticeRepository notices, PushDeviceRepository devices) {
        this.users = users;
        this.notices = notices;
        this.devices = devices;
    }

    private UUID owner(Principal principal) {
        return users.getProfile(principal.getName()).getId();
    }

    public record Inbox(List<NotificationResponse> items, long unread) {}

    @GetMapping
    public Inbox inbox(Principal principal) {
        UUID id = owner(principal);
        return new Inbox(notices.findTop50ByOwnerIdOrderByCreatedAtDesc(id).stream()
                .map(NotificationResponse::from).toList(), notices.countByOwnerIdAndReadAtIsNull(id));
    }

    @PostMapping("/{id}/read")
    public void read(Principal principal, @PathVariable UUID id) {
        Notice n = notices.findByIdAndOwnerId(id, owner(principal))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (n.readAt == null) n.readAt = Instant.now();
    }

    @PostMapping("/read-all")
    public void all(Principal principal) {
        notices.markAll(owner(principal));
    }

    @PutMapping("/device")
    public void register(Principal principal, @Valid @RequestBody DeviceRequest request) {
        PushDevice device = new PushDevice();
        device.ownerId = owner(principal);
        device.token = request.token();
        devices.save(device);
    }

    @DeleteMapping("/device")
    public void remove(Principal principal, @Valid @RequestBody DeviceRequest request) {
        devices.deleteByTokenAndOwnerId(request.token(), owner(principal));
    }
}
