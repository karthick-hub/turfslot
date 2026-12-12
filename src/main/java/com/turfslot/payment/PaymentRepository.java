package com.turfslot.payment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    boolean existsByParticipantIdAndStatus(Long participantId, Payment.Status status);

    List<Payment> findByBookingIdOrderByCreatedAt(Long bookingId);

    @Query("select p.bookingId from Payment p where p.id = :id")
    Optional<Long> findBookingIdById(@Param("id") Long id);

    @Query("""
           select coalesce(sum(p.amount), 0) from Payment p
           where p.bookingId = :bookingId and p.status in :statuses
           """)
    BigDecimal sumAmount(@Param("bookingId") Long bookingId, @Param("statuses") Collection<Payment.Status> statuses);

    /**
     * Booking expired/cancelled: captured payments go back, `fraction` of each (1.0 = full, 0.5 = half).
     * The bulk UPDATE runs in the caller's transaction, so it commits together with the status change.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
           update Payment p set p.status = com.turfslot.payment.Payment.Status.REFUND_PENDING,
                  p.refundAmount = p.amount * :fraction, p.nextRefundAt = :now, p.updatedAt = :now
           where p.bookingId = :bookingId and p.status = com.turfslot.payment.Payment.Status.SUCCESS
           """)
    int markSuccessfulAsRefundPending(@Param("bookingId") Long bookingId, @Param("fraction") BigDecimal fraction,
                                      @Param("now") Instant now);

    /** One player swapped out: refund only that player's payments, in full. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
           update Payment p set p.status = com.turfslot.payment.Payment.Status.REFUND_PENDING,
                  p.refundAmount = p.amount, p.nextRefundAt = :now, p.updatedAt = :now
           where p.participantId = :participantId and p.status = com.turfslot.payment.Payment.Status.SUCCESS
           """)
    int markParticipantRefundPending(@Param("participantId") Long participantId, @Param("now") Instant now);

    @Query("""
           select coalesce(sum(p.amount), 0) from Payment p
           where p.participantId = :participantId and p.status = com.turfslot.payment.Payment.Status.SUCCESS
           """)
    BigDecimal sumSuccessfulForParticipant(@Param("participantId") Long participantId);

    @Query("""
           select p.id from Payment p
           where p.status = com.turfslot.payment.Payment.Status.REFUND_PENDING
             and (p.nextRefundAt is null or p.nextRefundAt <= :now)
           order by p.nextRefundAt
           """)
    List<Long> findRefundDueIds(@Param("now") Instant now, org.springframework.data.domain.Pageable page);

    /** Payments stuck in PENDING (gateway timed out / app crashed mid-payment). */
    @Query("""
           select p.id from Payment p
           where p.status = com.turfslot.payment.Payment.Status.PENDING and p.createdAt <= :before
           order by p.createdAt
           """)
    List<Long> findStalePendingIds(@Param("before") Instant before, org.springframework.data.domain.Pageable page);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") Long id);
}
