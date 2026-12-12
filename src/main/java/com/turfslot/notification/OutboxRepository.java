package com.turfslot.notification;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    /** Oldest first, skipping poison events that failed too often. */
    @Query("select e from OutboxEvent e where e.publishedAt is null and e.attempts < :maxAttempts order by e.id")
    List<OutboxEvent> findUnpublished(@Param("maxAttempts") int maxAttempts, Pageable page);

    List<OutboxEvent> findByBookingIdOrderById(Long bookingId);
}
