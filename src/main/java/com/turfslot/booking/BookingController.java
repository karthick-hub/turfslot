package com.turfslot.booking;

import com.turfslot.auth.AuthUser;
import com.turfslot.booking.BookingDtos.BookingResponse;
import com.turfslot.booking.BookingDtos.HoldRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/bookings")
public class BookingController {

    private final BookingService service;
    private final TeamService team;

    public BookingController(BookingService service, TeamService team) {
        this.service = service;
        this.team = team;
    }

    /** Booking full? Queue up. You'll be notified when a spot opens. */
    @PostMapping("/waitlist")
    @PreAuthorize("hasRole('PLAYER')")
    public TeamService.WaitlistResult joinWaitlist(@AuthenticationPrincipal AuthUser user,
                                                   @Valid @RequestBody BookingDtos.JoinRequest req) {
        return team.joinWaitlist(user, req.inviteCode());
    }

    /** Leave a booking (or decline a swap offer). On a CONFIRMED game this starts a swap with the waitlist. */
    @PostMapping("/{id}/leave")
    public BookingDtos.LeaveResult leave(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return team.leave(user, id);
    }

    /** Captain holds a slot for 15 minutes while the team pays (payments: Week 3). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('PLAYER')")
    public BookingResponse hold(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody HoldRequest req) {
        return BookingResponse.from(service.hold(user, req));
    }

    @GetMapping("/me")
    public List<BookingResponse> mine(@AuthenticationPrincipal AuthUser user) {
        return service.myBookings(user).stream().map(BookingResponse::from).toList();
    }

    /** Visible to every participant: who paid, collected, remaining. */
    @GetMapping("/{id}")
    public BookingDtos.BookingDetails get(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return service.details(user, id);
    }

    @PostMapping("/join")
    @PreAuthorize("hasRole('PLAYER')")
    public BookingResponse join(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody BookingDtos.JoinRequest req) {
        return BookingResponse.from(service.join(user, req.inviteCode()));
    }

    @PostMapping("/{id}/cancel")
    public BookingDtos.CancelResult cancel(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return service.cancel(user, id);
    }
}
