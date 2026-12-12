package com.turfslot.turf;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TurfRepository extends JpaRepository<Turf, Long> {
    List<Turf> findByActiveTrue();
    List<Turf> findByOwnerId(Long ownerId);
}
