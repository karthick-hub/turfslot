package com.turfslot.booking;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface WaitlistRepository extends JpaRepository<WaitlistEntry, Long> {
    Optional<WaitlistEntry> findFirstByBookingIdAndStatusOrderByCreatedAtAscIdAsc(Long bookingId, WaitlistEntry.Status status);
    boolean existsByBookingIdAndUserId(Long bookingId, Long userId);
    boolean existsByBookingIdAndStatus(Long bookingId, WaitlistEntry.Status status);
    long countByBookingIdAndStatus(Long bookingId, WaitlistEntry.Status status);
}
