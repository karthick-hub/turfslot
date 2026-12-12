package com.turfslot.booking;

import com.turfslot.auth.AuthUser;
import com.turfslot.common.exception.NotFoundException;
import com.turfslot.slot.Slot;
import com.turfslot.slot.SlotRepository;
import com.turfslot.turf.Turf;
import com.turfslot.turf.TurfRepository;
import com.turfslot.user.User;
import com.turfslot.user.UserRepository;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Read-only "screen" endpoints for the app UI: one call returns everything a screen needs
 * (turf name, slot time, player names) so the client doesn't make N requests.
 */
@RestController
@RequestMapping("/api/games")
public class GameViewController {

    public record Player(Long userId, String name, BigDecimal shareAmount, BookingParticipant.Status status, boolean captain) { }

    public record Game(Long bookingId, BookingStatus status, String turfName, String location,
                       LocalDate date, LocalTime startTime, LocalTime endTime,
                       BigDecimal total, BigDecimal shareAmount, BigDecimal collected, BigDecimal remaining,
                       int minPlayers, int maxPlayers, String inviteCode, Instant holdExpiresAt,
                       boolean iAmCaptain, BookingParticipant.Status myStatus, List<Player> players) { }

    private final BookingService bookingService;
    private final BookingRepository bookings;
    private final GameQueries queries;
    private final SlotRepository slots;
    private final TurfRepository turfs;
    private final UserRepository users;

    public GameViewController(BookingService bookingService, BookingRepository bookings, GameQueries queries,
                              SlotRepository slots, TurfRepository turfs, UserRepository users) {
        this.bookingService = bookingService;
        this.bookings = bookings;
        this.queries = queries;
        this.slots = slots;
        this.turfs = turfs;
        this.users = users;
    }

    @GetMapping("/mine")
    @Transactional(readOnly = true)
    public List<Game> mine(@AuthenticationPrincipal AuthUser user) {
        return queries.findAllForUser(user.id()).stream()
                .map(BookingParticipant::getBookingId).distinct()
                .map(id -> view(user, id)).toList();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Game one(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return view(user, id);
    }

    private Game view(AuthUser user, Long bookingId) {
        BookingDtos.BookingDetails d = bookingService.details(user, bookingId);   // also checks access
        Booking b = bookings.findById(bookingId).orElseThrow(() -> new NotFoundException("Booking not found"));
        Slot s = slots.findById(b.getSlotId()).orElseThrow();
        Turf t = turfs.findById(s.getTurfId()).orElseThrow();
        Map<Long, String> names = users.findAllById(d.participants().stream().map(BookingDtos.ParticipantView::userId).toList())
                .stream().collect(Collectors.toMap(User::getId, User::getName, (a, c) -> a));
        List<Player> players = d.participants().stream()
                .map(p -> new Player(p.userId(), names.getOrDefault(p.userId(), "Player"), p.shareAmount(), p.status(),
                        p.userId().equals(b.getCaptainId())))
                .toList();
        BookingParticipant.Status mine = d.participants().stream().filter(p -> p.userId().equals(user.id()))
                .reduce((a, c) -> c).map(BookingDtos.ParticipantView::status).orElse(null);
        return new Game(b.getId(), b.getStatus(), t.getName(), t.getLocation(), s.getSlotDate(), s.getStartTime(), s.getEndTime(),
                b.getTotalAmount(), b.shareAmount(), d.collected(), d.remaining(), b.getMinPlayers(), b.getMaxPlayers(),
                b.getInviteCode(), b.getHoldExpiresAt(), b.getCaptainId().equals(user.id()), mine, players);
    }
}
