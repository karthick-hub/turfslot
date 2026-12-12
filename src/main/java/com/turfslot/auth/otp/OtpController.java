package com.turfslot.auth.otp;

import com.turfslot.auth.AuthController;
import com.turfslot.auth.AuthUser;
import com.turfslot.auth.JwtService;
import com.turfslot.common.ApiError;
import com.turfslot.user.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@RestController
@RequestMapping("/api/auth/otp")
public class OtpController {

    public record SendRequest(@NotBlank @Pattern(regexp = "[6-9][0-9]{9}", message = "Enter a valid 10-digit mobile number") String phone) { }

    public record VerifyRequest(
            @NotBlank @Pattern(regexp = "[6-9][0-9]{9}", message = "Enter a valid 10-digit mobile number") String phone,
            @NotBlank @Pattern(regexp = "[0-9]{6}", message = "The code has 6 digits") String code,
            @Size(max = 60) String name) { }

    private final OtpService otp;
    private final JwtService jwt;

    public OtpController(OtpService otp, JwtService jwt) {
        this.otp = otp;
        this.jwt = jwt;
    }

    @PostMapping("/send")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public OtpService.SendResult send(@Valid @RequestBody SendRequest req) {
        return otp.send(req.phone());
    }

    @PostMapping("/verify")
    public AuthController.TokenResponse verify(@Valid @RequestBody VerifyRequest req) {
        User u = otp.verify(req.phone(), req.code(), req.name());
        return new AuthController.TokenResponse(jwt.generate(new AuthUser(u.getId(), u.getRole())),
                jwt.expirySeconds(), u.getId(), u.getRole(), u.getName());
    }

    @ExceptionHandler(OtpService.TooSoonException.class)
    ResponseEntity<ApiError> tooSoon(OtpService.TooSoonException ex, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.retryAfterSeconds()))
                .body(new ApiError(Instant.now(), 429, "Too Many Requests", ex.getMessage(), req.getRequestURI(), null));
    }

    @ExceptionHandler(OtpService.DeliveryFailedException.class)
    ResponseEntity<ApiError> deliveryFailed(OtpService.DeliveryFailedException ex, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(new ApiError(Instant.now(), 502, "Bad Gateway", ex.getMessage(), req.getRequestURI(), null));
    }

    @ExceptionHandler(OtpService.NameRequiredException.class)
    ResponseEntity<ApiError> nameRequired(OtpService.NameRequiredException ex, HttpServletRequest req) {
        // 428: the code was right, but we need one more field (the new user's name)
        return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED)
                .body(new ApiError(Instant.now(), 428, "Name Required", "NAME_REQUIRED", req.getRequestURI(), null));
    }
}
