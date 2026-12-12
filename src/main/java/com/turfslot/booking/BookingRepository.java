package com.turfslot.booking;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    /**
     * SELECT ... FOR UPDATE. Everything that changes money or booking status for one booking
     * (join, pay, finalize, expire, cancel) takes this lock first, so those operations run one
     * at a time per booking. Pessimistic here because a lost race means wrong money, and
     * contention per booking is tiny (max 30 players).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findByIdForUpdate(@Param("id") Long id);

    Optional<Booking> findByInviteCode(String inviteCode);

    long countByCaptainIdAndStatus(Long captainId, BookingStatus status);

    List<Booking> findByCaptainIdOrderByCreatedAtDesc(Long captainId);

    /** Only IDs: each one is then expired in its own small transaction, so one failure doesn't roll back the rest. */
    @Query("""
           select b.id from Booking b
           where b.status = com.turfslot.booking.BookingStatus.HELD and b.holdExpiresAt <= :now
           order by b.holdExpiresAt
           """)
    List<Long> findExpiredHoldIds(@Param("now") Instant now, org.springframework.data.domain.Pageable page);
}
