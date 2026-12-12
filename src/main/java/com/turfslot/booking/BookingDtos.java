package com.turfslot.booking;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class BookingDtos {

    private BookingDtos() { }

    public record HoldRequest(
            @NotNull Long slotId,
            @Min(2) @Max(30) int minPlayers,
            @Min(2) @Max(30) int maxPlayers) { }

    public record JoinRequest(@NotBlank String inviteCode) { }

    public record BookingResponse(Long id, Long slotId, Long captainId, BookingStatus status, BigDecimal totalAmount,
                                  BigDecimal shareAmount, int minPlayers, int maxPlayers, String inviteCode,
                                  Instant holdExpiresAt, Instant createdAt) {
        public static BookingResponse from(Booking b) {
            return new BookingResponse(b.getId(), b.getSlotId(), b.getCaptainId(), b.getStatus(), b.getTotalAmount(),
                    b.shareAmount(), b.getMinPlayers(), b.getMaxPlayers(), b.getInviteCode(),
                    b.getHoldExpiresAt(), b.getCreatedAt());
        }
    }

    public record CancelResult(Long bookingId, BookingStatus status, BigDecimal refundFraction) { }

    public record LeaveResult(String outcome, String message) { }

    public record ParticipantView(Long userId, BigDecimal shareAmount, BookingParticipant.Status status) { }

    /** What the team sees on the booking screen: who paid, how much is left. */
    public record BookingDetails(BookingResponse booking, BigDecimal collected, BigDecimal remaining,
                                 long paidPlayers, List<ParticipantView> participants) {
        static BookingDetails of(Booking b, BigDecimal collected, List<BookingParticipant> people) {
            BigDecimal remaining = b.getTotalAmount().subtract(collected).max(BigDecimal.ZERO);
            long paid = people.stream().filter(p -> p.getStatus() == BookingParticipant.Status.PAID
                    || p.getStatus() == BookingParticipant.Status.DROP_REQUESTED).count();
            return new BookingDetails(BookingResponse.from(b), collected, remaining, paid,
                    people.stream().map(p -> new ParticipantView(p.getUserId(), p.getShareAmount(), p.getStatus())).toList());
        }
    }
}
