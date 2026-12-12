package com.turfslot.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** With demo mode off (real sites), the API must never return the code. Also checks the 30 s resend gap. */
@SpringBootTest(properties = {"app.otp.demo-show-code=false", "app.otp.demo-phone-prefix=90000000"})
@AutoConfigureMockMvc
class OtpProductionModeTest {

    @Autowired MockMvc mvc;

    @Test
    void codeIsNotInTheResponse_andQuickResendIsRefused() throws Exception {
        String body = "{\"phone\":\"6123456789\"}";
        mvc.perform(post("/api/auth/otp/send").contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(r -> { r.setRemoteAddr("10.78.0.1"); return r; }))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.demoCode").doesNotExist())
                .andExpect(jsonPath("$.expiresInSeconds").value(300));
        mvc.perform(post("/api/auth/otp/send").contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(r -> { r.setRemoteAddr("10.78.0.1"); return r; }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void seededDemoNumber_getsItsCodeOnScreen_evenWithDeliveryOn() throws Exception {
        mvc.perform(post("/api/auth/otp/send").contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"9000000003\"}")
                        .with(r -> { r.setRemoteAddr("10.78.0.2"); return r; }))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.demoCode").isString());
    }
}
