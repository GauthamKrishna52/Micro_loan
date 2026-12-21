package com.microloan.Micro_loan.user.phone;

import com.microloan.Micro_loan.user.entity.User;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "user_phone")
class UserPhone {
    @Id @GeneratedValue
    private UUID id;

    @Version
    private long version;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", unique = true, nullable = false)
    User user;

    @Column(name = "lookup_hash", unique = true, nullable = false, length = 64)
    String lookupHash;

    @Column(nullable = false, length = 4)
    String lastFour;

    @Column(nullable = false)
    boolean discoverable;

    protected UserPhone() {}

    UserPhone(User user) {
        this.user = user;
    }
}
