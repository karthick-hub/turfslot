package com.turfslot.booking;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    private static final AtomicLong PHONE = new AtomicLong(7_000_000_000L);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private String register(String role) throws Exception {
        String res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"T\",\"phone\":\"" + PHONE.incrementAndGet()
                                + "\",\"password\":\"password123\",\"role\":\"" + role + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return "Bearer " + mapper.readTree(res).get("accessToken").asText();
    }

    private long id(String json) throws Exception {
        return mapper.readTree(json).get("id").asLong();
    }

    /** Creates a turf + slot and returns the slot id. */
    private long slot(String owner, String start, String end) throws Exception {
        long turfId = id(mvc.perform(post("/api/turfs").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"A\",\"location\":\"CBE\",\"basePricePerHour\":1000}"))
                .andReturn().getResponse().getContentAsString());
        return id(mvc.perform(post("/api/turfs/" + turfId + "/slots").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"" + LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.TUESDAY)) + "\",\"startTime\":\"" + start
                                + "\",\"endTime\":\"" + end + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private org.springframework.test.web.servlet.ResultActions hold(String token, long slotId) throws Exception {
        return mvc.perform(post("/api/bookings").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"slotId\":" + slotId + ",\"minPlayers\":10,\"maxPlayers\":12}"));
    }

    @Test
    void holdThenCancel_releasesSlot_andCancelTwiceIs409() throws Exception {
        String owner = register("TURF_OWNER");
        String player = register("PLAYER");
        long slotId = slot(owner, "18:00", "19:00");

        long bookingId = id(hold(player, slotId)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("HELD"))
                .andExpect(jsonPath("$.totalAmount").value(1000.00))
                .andReturn().getResponse().getContentAsString());

        hold(register("PLAYER"), slotId).andExpect(status().isConflict());   // already held

        mvc.perform(post("/api/bookings/" + bookingId + "/cancel").header("Authorization", player))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/bookings/" + bookingId + "/cancel").header("Authorization", player))
                .andExpect(status().isConflict());

        hold(register("PLAYER"), slotId).andExpect(status().isCreated());   // free again
    }

    @Test
    void ownerCannotHold_andStrangerCannotSeeOrCancel() throws Exception {
        String owner = register("TURF_OWNER");
        long slotId = slot(owner, "07:00", "08:00");
        hold(owner, slotId).andExpect(status().isForbidden());

        long bookingId = id(hold(register("PLAYER"), slotId).andReturn().getResponse().getContentAsString());
        String stranger = register("PLAYER");
        mvc.perform(get("/api/bookings/" + bookingId).header("Authorization", stranger))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/bookings/" + bookingId + "/cancel").header("Authorization", stranger))
                .andExpect(status().isForbidden());
    }

    @Test
    void thirdActiveHoldIsRejected() throws Exception {
        String owner = register("TURF_OWNER");
        String player = register("PLAYER");
        hold(player, slot(owner, "09:00", "10:00")).andExpect(status().isCreated());
        hold(player, slot(owner, "10:00", "11:00")).andExpect(status().isCreated());
        hold(player, slot(owner, "11:00", "12:00")).andExpect(status().isConflict());
    }

    @Test
    void invalidPlayerCounts() throws Exception {
        String owner = register("TURF_OWNER");
        long slotId = slot(owner, "13:00", "14:00");
        String player = register("PLAYER");
        mvc.perform(post("/api/bookings").header("Authorization", player).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slotId\":" + slotId + ",\"minPlayers\":12,\"maxPlayers\":10}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/bookings").header("Authorization", player).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slotId\":" + slotId + ",\"minPlayers\":1,\"maxPlayers\":50}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.minPlayers").exists());
    }
}
