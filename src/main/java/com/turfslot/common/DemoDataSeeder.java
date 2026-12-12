package com.turfslot.common;

import com.turfslot.slot.PricingPolicy;
import com.turfslot.slot.Slot;
import com.turfslot.slot.SlotRepository;
import com.turfslot.turf.Turf;
import com.turfslot.turf.TurfRepository;
import com.turfslot.user.Role;
import com.turfslot.user.User;
import com.turfslot.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Dev and demo profiles only: fills the in-memory DB with turfs, a week of hourly slots and demo players,
 * so the app has something to show on first start. Off in tests (app.seed.enabled=false).
 */
@Component
@Profile({"dev", "demo"})
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true", matchIfMissing = true)
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);
    public static final String DEMO_PASSWORD = "password123";

    private final UserRepository users;
    private final TurfRepository turfs;
    private final SlotRepository slots;
    private final PasswordEncoder encoder;
    private final Clock clock;

    public DemoDataSeeder(UserRepository users, TurfRepository turfs, SlotRepository slots,
                          PasswordEncoder encoder, Clock clock) {
        this.users = users;
        this.turfs = turfs;
        this.slots = slots;
        this.encoder = encoder;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.existsByPhone("9000000000")) {
            topUpSlots();   // long-running demo site: keep the next 7 days bookable
            return;
        }
        String hash = encoder.encode(DEMO_PASSWORD);
        User owner = users.save(new User("Ravi (owner)", "9000000000", hash, Role.TURF_OWNER));
        String[][] players = { {"Karthick", "9000000001"}, {"Arun", "9000000002"}, {"Bala", "9000000003"},
                {"Chandru", "9000000004"}, {"Dinesh", "9000000005"} };
        for (String[] p : players) users.save(new User(p[0], p[1], hash, Role.PLAYER));

        Object[][] turfData = {
                {"KPR Arena", "Arasur, Coimbatore", "1200"},
                {"Goal Street", "Saravanampatti, Coimbatore", "1000"},
                {"The Box Cricket Hub", "Gandhipuram, Coimbatore", "900"},
                {"Kovai Kick Off", "Peelamedu, Coimbatore", "1400"} };
        LocalDate today = LocalDate.now(clock);
        List<Slot> all = new ArrayList<>();
        for (Object[] t : turfData) {
            BigDecimal rate = new BigDecimal((String) t[2]);
            Turf turf = turfs.save(new Turf(owner.getId(), (String) t[0], (String) t[1], rate));
            for (int d = 0; d < 7; d++) {
                LocalDate date = today.plusDays(d);
                for (int h = 6; h < 23; h++) {
                    LocalTime start = LocalTime.of(h, 0);
                    all.add(new Slot(turf.getId(), date, start, start.plusHours(1),
                            PricingPolicy.price(rate, date, start, start.plusHours(1))));
                }
            }
        }
        slots.saveAll(all);
        log.info("Demo data: 4 turfs, {} slots, players 9000000001-9000000005 (password {})", all.size(), DEMO_PASSWORD);
    }

    /** Adds any missing hourly slots for the next 7 days to every demo turf (existing slots are left alone). */
    private void topUpSlots() {
        LocalDate today = LocalDate.now(clock);
        List<Slot> added = new ArrayList<>();
        for (Turf turf : turfs.findByActiveTrue()) {
            for (int d = 0; d < 7; d++) {
                LocalDate date = today.plusDays(d);
                if (!slots.findByTurfIdAndSlotDateOrderByStartTime(turf.getId(), date).isEmpty()) continue;
                for (int h = 6; h < 23; h++) {
                    LocalTime start = LocalTime.of(h, 0);
                    added.add(new Slot(turf.getId(), date, start, start.plusHours(1),
                            PricingPolicy.price(turf.getBasePricePerHour(), date, start, start.plusHours(1))));
                }
            }
        }
        slots.saveAll(added);
        if (!added.isEmpty()) log.info("Demo data: added {} slots for the coming week", added.size());
    }
}
