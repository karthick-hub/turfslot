package com.turfslot.booking;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface GameQueries extends JpaRepository<BookingParticipant, Long> {
    @Query("select p from BookingParticipant p where p.userId = :uid order by p.id desc")
    List<BookingParticipant> findAllForUser(@Param("uid") Long userId);
}
