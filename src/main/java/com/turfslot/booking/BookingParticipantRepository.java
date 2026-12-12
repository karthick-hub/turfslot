package com.turfslot.booking;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface BookingParticipantRepository extends JpaRepository<BookingParticipant, Long> {
    Optional<BookingParticipant> findByBookingIdAndUserId(Long bookingId, Long userId);
    boolean existsByBookingIdAndUserId(Long bookingId, Long userId);
    long countByBookingIdAndStatusIn(Long bookingId, Collection<BookingParticipant.Status> statuses);
    long countByBookingIdAndStatus(Long bookingId, BookingParticipant.Status status);
    List<BookingParticipant> findByBookingIdOrderByJoinedAt(Long bookingId);
    List<BookingParticipant> findByBookingIdAndStatusIn(Long bookingId, Collection<BookingParticipant.Status> statuses);

    /** Replacement offers whose deadline passed. */
    @Query("""
           select p.id from BookingParticipant p
           where p.status = com.turfslot.booking.BookingParticipant.Status.JOINED
             and p.replacesParticipantId is not null and p.offerExpiresAt <= :now
           """)
    List<Long> findExpiredOfferIds(@Param("now") Instant now);
}
