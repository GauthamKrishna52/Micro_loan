package com.microloan.Micro_loan.user.phone;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface UserPhoneRepository extends JpaRepository<UserPhone, UUID> {
    Optional<UserPhone> findByUser_Id(UUID userId);

    boolean existsByLookupHashAndUser_IdNot(String lookupHash, UUID userId);

    @Query("""
        select p from UserPhone p join fetch p.user u
        where p.lookupHash in :hashes and p.discoverable = true
        and u.enabled = true and u.id <> :viewer
        """)
    List<UserPhone> matches(@Param("viewer") UUID viewer, @Param("hashes") Set<String> hashes);
}
