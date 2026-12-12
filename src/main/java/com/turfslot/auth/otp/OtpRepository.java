package com.turfslot.auth.otp;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface OtpRepository extends JpaRepository<OtpCode, Long> {

    Optional<OtpCode> findFirstByPhoneOrderByCreatedAtDesc(String phone);

    long countByPhoneAndCreatedAtAfter(String phone, Instant since);

    /** The newest unused code for a phone, locked so two verify calls can't both use it. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OtpCode o where o.phone = :phone and o.consumedAt is null order by o.createdAt desc limit 1")
    Optional<OtpCode> findLatestOpenForUpdate(@Param("phone") String phone);

    /** A new code makes every older one useless. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update OtpCode o set o.consumedAt = :now where o.phone = :phone and o.consumedAt is null")
    int retireOpenCodes(@Param("phone") String phone, @Param("now") Instant now);
}
