package com.turfslot.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.turfslot.auth.otp.OtpRepository;
import com.turfslot.notification.OutboxEvent;
import com.turfslot.notification.WhatsAppNotificationPublisher;
import com.turfslot.notification.whatsapp.MessageSender;
import com.turfslot.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// resend gap 0 so tests can ask for several codes in a row; the per-hour cap is tested instead
@SpringBootTest(properties = {"app.otp.resend-seconds=0", "app.otp.demo-show-code=true"})
@AutoConfigureMockMvc
class OtpLoginTest {

    private static final AtomicInteger IP = new AtomicInteger(1);

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired OtpRepository otps;
    @Autowired UserRepository users;
    @Autowired WhatsAppNotificationPublisher publisher;
    @MockitoBean MessageSender sender;   // a mock: delivers() == false, so the demo code is returned

    private final String ip = "10.77.0." + IP.getAndIncrement();   // own rate-limit bucket per test

    private String newPhone() { return "7" + (100_000_000 + ThreadLocalRandom.current().nextInt(899_999_999)); }

    private ResultActions postJson(String url, String body) throws Exception {
        return mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body)
                .with(r -> { r.setRemoteAddr(ip); return r; }));
    }

    private String sendCode(String phone) throws Exception {
        String res = postJson("/api/auth/otp/send", "{\"phone\":\"" + phone + "\"}")
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("demoCode").asText();
    }

    private ResultActions verifyCode(String phone, String code, String name) throws Exception {
        String nameJson = name == null ? "null" : "\"" + name + "\"";
        return postJson("/api/auth/otp/verify", "{\"phone\":\"" + phone + "\",\"code\":\"" + code + "\",\"name\":" + nameJson + "}");
    }

    @Test
    void newNumber_codeOk_asksForName_thenCreatesPlayerAndLogsIn() throws Exception {
        String phone = newPhone();
        String code = sendCode(phone);
        verify(sender).send(eq(phone), contains(code));     // went to WhatsApp

        verifyCode(phone, code, null).andExpect(status().is(428))
                .andExpect(jsonPath("$.message").value("NAME_REQUIRED"));
        assertThat(users.findByPhone(phone)).isEmpty();      // no half-created account

        String res = verifyCode(phone, code, "Gokul").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Gokul"))
                .andExpect(jsonPath("$.role").value("PLAYER"))
                .andReturn().getResponse().getContentAsString();
        String token = json.readTree(res).get("accessToken").asText();
        mvc.perform(get("/api/games/mine").header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        verifyCode(phone, code, "Gokul").andExpect(status().isUnauthorized());   // single use
    }

    @Test
    void existingUser_logsInWithoutName() throws Exception {
        String phone = newPhone();
        verifyCode(phone, sendCode(phone), "Hari").andExpect(status().isOk());
        verifyCode(phone, sendCode(phone), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Hari"));
        assertThat(users.findByPhone(phone)).isPresent();
    }

    @Test
    void fiveWrongCodes_blockTheCode_evenTheRightOneFailsAfter() throws Exception {
        String phone = newPhone();
        String code = sendCode(phone);
        String wrong = code.equals("000000") ? "111111" : "000000";
        for (int i = 4; i >= 1; i--) {
            verifyCode(phone, wrong, "X").andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("Wrong code. " + i + " attempt" + (i == 1 ? "" : "s") + " left."));
        }
        verifyCode(phone, wrong, "X").andExpect(status().isUnauthorized());
        verifyCode(phone, code, "X").andExpect(status().isUnauthorized());     // burned
        assertThat(users.findByPhone(phone)).isEmpty();
    }

    @Test
    void newCodeReplacesOldOne() throws Exception {
        String phone = newPhone();
        String first = sendCode(phone);
        String second = sendCode(phone);
        if (!first.equals(second)) verifyCode(phone, first, "Y").andExpect(status().isUnauthorized());
        verifyCode(phone, second, "Y").andExpect(status().isOk());
    }

    @Test
    void codeIsStoredHashed_neverInPlainText() throws Exception {
        String phone = newPhone();
        String code = sendCode(phone);
        var row = otps.findFirstByPhoneOrderByCreatedAtDesc(phone).orElseThrow();
        assertThat(row.getCodeHash()).hasSize(64).doesNotContain(code);
        assertThat(row.getExpiresAt()).isAfter(Instant.now().plusSeconds(4 * 60));
    }

    @Test
    void sixthCodeInAnHour_isRefused() throws Exception {
        String phone = newPhone();
        for (int i = 0; i < 5; i++) sendCode(phone);
        postJson("/api/auth/otp/send", "{\"phone\":\"" + phone + "\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void invalidInput_isRejected() throws Exception {
        postJson("/api/auth/otp/send", "{\"phone\":\"12345\"}").andExpect(status().isBadRequest());
        postJson("/api/auth/otp/verify", "{\"phone\":\"9876543210\",\"code\":\"12ab\"}").andExpect(status().isBadRequest());
    }

    @Test
    void bookingNotification_goesToPlayersWhatsApp() throws Exception {
        String phone = newPhone();
        verifyCode(phone, sendCode(phone), "Mani").andExpect(status().isOk());
        Long userId = users.findByPhone(phone).orElseThrow().getId();

        publisher.publish(new OutboxEvent(OutboxEvent.Type.BOOKING_CONFIRMED, userId, 1L,
                "Game on! Booking #1 is confirmed.", Instant.now()));

        verify(sender).send(eq(phone), contains("Game on! Booking #1 is confirmed."));
    }

    @Test
    void whatsAppDown_friendly502_andNoCodeStored() throws Exception {
        String phone = newPhone();
        org.mockito.Mockito.doThrow(new RuntimeException("provider down")).when(sender).send(eq(phone), anyString());
        postJson("/api/auth/otp/send", "{\"phone\":\"" + phone + "\"}")
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("couldn't send")));
        assertThat(otps.findFirstByPhoneOrderByCreatedAtDesc(phone)).isEmpty();
    }
}
