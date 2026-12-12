package com.turfslot.payment;

import com.fasterxml.jackson.databind.JsonNode;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** End-to-end over HTTP: hold -> share invite code -> join -> pay -> confirmed. */
@SpringBootTest
@AutoConfigureMockMvc
class PaymentApiTest {

    private static final AtomicLong PHONE = new AtomicLong(6_500_000_000L);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private String register(String role) throws Exception {
        String res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"T\",\"phone\":\"" + PHONE.incrementAndGet()
                                + "\",\"password\":\"password123\",\"role\":\"" + role + "\"}"))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + mapper.readTree(res).get("accessToken").asText();
    }

    private JsonNode json(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString());
    }

    @Test
    void fullTeamFlowOverHttp() throws Exception {
        String owner = register("TURF_OWNER");
        long turfId = json(mvc.perform(post("/api/turfs").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"A\",\"location\":\"CBE\",\"basePricePerHour\":600}"))).get("id").asLong();
        long slotId = json(mvc.perform(post("/api/turfs/" + turfId + "/slots").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"date\":\"" + LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.WEDNESDAY)) + "\",\"startTime\":\"19:00\",\"endTime\":\"20:00\"}")))
                .get("id").asLong();

        String captain = register("PLAYER");
        JsonNode booking = json(mvc.perform(post("/api/bookings").header("Authorization", captain)
                .contentType(MediaType.APPLICATION_JSON).content("{\"slotId\":" + slotId + ",\"minPlayers\":2,\"maxPlayers\":2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shareAmount").value(300.00)));
        long bookingId = booking.get("id").asLong();
        String code = booking.get("inviteCode").asText();

        String friend = register("PLAYER");
        mvc.perform(post("/api/bookings/join").header("Authorization", friend).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inviteCode\":\"" + code + "\"}"))
                .andExpect(status().isOk());

        // missing / too-short key -> 400
        mvc.perform(post("/api/bookings/" + bookingId + "/pay").header("Authorization", captain))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/bookings/" + bookingId + "/pay").header("Authorization", captain).header("Idempotency-Key", "abc"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/bookings/" + bookingId + "/pay").header("Authorization", captain)
                        .header("Idempotency-Key", "11111111-aaaa"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andExpect(jsonPath("$.status").value("SUCCESS"));
        // double tap
        mvc.perform(post("/api/bookings/" + bookingId + "/pay").header("Authorization", captain)
                        .header("Idempotency-Key", "11111111-aaaa"))
                .andExpect(header().string("Idempotent-Replayed", "true"));

        mvc.perform(post("/api/bookings/" + bookingId + "/pay").header("Authorization", friend)
                        .header("Idempotency-Key", "22222222-bbbb"))
                .andExpect(jsonPath("$.status").value("SUCCESS"));

        mvc.perform(get("/api/bookings/" + bookingId).header("Authorization", friend))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.collected").value(600.00))
                .andExpect(jsonPath("$.remaining").value(0))
                .andExpect(jsonPath("$.paidPlayers").value(2));

        mvc.perform(get("/api/turfs/" + turfId + "/slots").param("date", LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.WEDNESDAY)).toString()))
                .andExpect(jsonPath("$[0].status").value("BOOKED"));
    }
}
