package com.turfslot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Week1FlowTest {

    private static final AtomicInteger PHONE = new AtomicInteger(900000000);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private String register(String role) throws Exception {
        String body = """
                {"name":"Test","phone":"%d","password":"password123","role":"%s"}
                """.formatted(9_000_000_000L + PHONE.incrementAndGet(), role);
        String res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return "Bearer " + mapper.readTree(res).get("accessToken").asText();
    }

    private long createTurf(String token) throws Exception {
        String res = mvc.perform(post("/api/turfs").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"KPR Arena","location":"Arasur, Coimbatore","basePricePerHour":1200}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(res).get("id").asLong();
    }

    @Test
    void ownerCreatesTurfAndSlot_priceIsProrated() throws Exception {
        String owner = register("TURF_OWNER");
        long turfId = createTurf(owner);
        String date = LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY)).toString(); // weekday: no peak pricing

        String res = mvc.perform(post("/api/turfs/" + turfId + "/slots").header("Authorization", owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"" + date + "\",\"startTime\":\"18:00\",\"endTime\":\"19:30\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode slot = mapper.readTree(res);
        org.assertj.core.api.Assertions.assertThat(slot.get("price").decimalValue()).isEqualByComparingTo("1800.00");

        mvc.perform(get("/api/turfs/" + turfId + "/slots").param("date", date))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void overlappingSlotIsRejected() throws Exception {
        String owner = register("TURF_OWNER");
        long turfId = createTurf(owner);
        String date = LocalDate.now().plusDays(1).toString();
        String url = "/api/turfs/" + turfId + "/slots";

        mvc.perform(post(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"" + date + "\",\"startTime\":\"18:00\",\"endTime\":\"19:00\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"" + date + "\",\"startTime\":\"18:30\",\"endTime\":\"19:30\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void playerCannotCreateTurf() throws Exception {
        String player = register("PLAYER");
        mvc.perform(post("/api/turfs").header("Authorization", player).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"X\",\"location\":\"Y\",\"basePricePerHour\":500}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerCannotTouchAnotherOwnersTurf() throws Exception {
        long turfId = createTurf(register("TURF_OWNER"));
        String otherOwner = register("TURF_OWNER");
        mvc.perform(post("/api/turfs/" + turfId + "/slots").header("Authorization", otherOwner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"" + LocalDate.now().plusDays(1) + "\",\"startTime\":\"06:00\",\"endTime\":\"07:00\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void noTokenGives401_badJsonGives400_validationListsFields() throws Exception {
        mvc.perform(post("/api/turfs").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed JSON request body"));

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"phone\":\"123\",\"password\":\"x\",\"role\":\"PLAYER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.phone").exists())
                .andExpect(jsonPath("$.fieldErrors.password").exists());
    }

    @Test
    void duplicatePhoneGives409_wrongPasswordGives401() throws Exception {
        String body = "{\"name\":\"A\",\"phone\":\"9876543210\",\"password\":\"password123\",\"role\":\"PLAYER\"}";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"9876543210\",\"password\":\"wrongpass1\"}"))
                .andExpect(status().isUnauthorized());
    }
}
