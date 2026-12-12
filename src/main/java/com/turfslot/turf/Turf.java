package com.turfslot.turf;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "turfs")
public class Turf {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String location;

    // BigDecimal, never double, for money: 0.1 + 0.2 != 0.3 in floating point
    @Column(name = "base_price_per_hour", nullable = false)
    private BigDecimal basePricePerHour;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Turf() { }

    public Turf(Long ownerId, String name, String location, BigDecimal basePricePerHour) {
        this.ownerId = ownerId;
        this.name = name;
        this.location = location;
        this.basePricePerHour = basePricePerHour;
    }

    public void update(String name, String location, BigDecimal basePricePerHour) {
        this.name = name;
        this.location = location;
        this.basePricePerHour = basePricePerHour;
    }

    public void deactivate() { this.active = false; }

    public boolean isOwnedBy(Long userId) { return ownerId.equals(userId); }

    public Long getId() { return id; }
    public Long getOwnerId() { return ownerId; }
    public String getName() { return name; }
    public String getLocation() { return location; }
    public BigDecimal getBasePricePerHour() { return basePricePerHour; }
    public boolean isActive() { return active; }
}
