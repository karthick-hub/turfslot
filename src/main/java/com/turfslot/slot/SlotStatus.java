package com.turfslot.slot;

public enum SlotStatus {
    AVAILABLE,
    HELD,     // Week 2: captain is collecting payments (15-min hold)
    BOOKED,
    BLOCKED   // owner closed it (maintenance, private event)
}
