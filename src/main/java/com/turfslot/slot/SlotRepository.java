package com.turfslot.slot;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public interface SlotRepository extends JpaRepository<Slot, Long> {

    List<Slot> findByTurfIdAndSlotDateOrderByStartTime(Long turfId, LocalDate date);

    /**
     * Atomic compare-and-set on slot status. THE double-booking guard.
     *
     * "UPDATE ... WHERE status = :from" runs as one statement; the database row lock means that
     * if 100 captains fire at once, exactly one sees status=AVAILABLE and gets 1 row updated.
     * The other 99 get 0 rows -> we return 409. No read-then-write gap, so no race.
     *
     * version is bumped too, so any stale @Version-based write elsewhere also fails.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
           update Slot s set s.status = :to, s.version = s.version + 1
           where s.id = :id and s.status = :from
           """)
    int transition(@Param("id") Long id, @Param("from") SlotStatus from, @Param("to") SlotStatus to);

    /** Two ranges overlap when each one starts before the other ends. */
    @Query("""
           select count(s) > 0 from Slot s
           where s.turfId = :turfId and s.slotDate = :date
             and s.startTime < :end and s.endTime > :start
           """)
    boolean existsOverlapping(@Param("turfId") Long turfId, @Param("date") LocalDate date,
                              @Param("start") LocalTime start, @Param("end") LocalTime end);
}
