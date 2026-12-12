package com.turfslot.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turfslot.auth.AuthUser;
import com.turfslot.common.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;

/**
 * Runs after JwtAuthFilter, so it knows who the user is.
 *
 *  POST /api/auth/login, /api/auth/otp/*   per IP -> stops password and OTP brute force
 *  POST /api/bookings            per user  -> stops one person hoarding slots (makes the "2 holds" rule strict in practice)
 *  POST /api/bookings/{id}/pay|cover per user -> stops payment spam
 *
 * Rejected requests get 429 Too Many Requests + Retry-After, before reaching any controller or DB.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter limiter;
    private final ObjectMapper mapper;
    private final int loginPerMinute;
    private final int holdsPerHour;
    private final int paymentsPerMinute;

    public RateLimitFilter(RateLimiter limiter, ObjectMapper mapper,
                           @Value("${app.ratelimit.login-per-minute}") int loginPerMinute,
                           @Value("${app.ratelimit.holds-per-hour}") int holdsPerHour,
                           @Value("${app.ratelimit.payments-per-minute}") int paymentsPerMinute) {
        this.limiter = limiter;
        this.mapper = mapper;
        this.loginPerMinute = loginPerMinute;
        this.holdsPerHour = holdsPerHour;
        this.paymentsPerMinute = paymentsPerMinute;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long wait = 0;
        if ("POST".equals(req.getMethod())) {
            String path = req.getRequestURI();
            Long userId = currentUserId();
            if (path.startsWith("/api/auth/otp/")) {
                // OTP send/verify share the login budget per IP; OtpService also limits per phone number
                wait = limiter.tryAcquire("login:" + req.getRemoteAddr(), loginPerMinute, Duration.ofMinutes(1));
            } else             if (path.equals("/api/auth/login")) {
                // X-Forwarded-For is ignored on purpose: clients can fake it unless a trusted proxy sets it.
                wait = limiter.tryAcquire("login:" + req.getRemoteAddr(), loginPerMinute, Duration.ofMinutes(1));
            } else if (userId != null && path.equals("/api/bookings")) {
                wait = limiter.tryAcquire("hold:" + userId, holdsPerHour, Duration.ofHours(1));
            } else if (userId != null && path.matches("/api/bookings/\\d+/(pay|cover)")) {
                wait = limiter.tryAcquire("pay:" + userId, paymentsPerMinute, Duration.ofMinutes(1));
            }
        }
        if (wait > 0) {
            res.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            res.setHeader("Retry-After", String.valueOf(wait));
            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(res.getOutputStream(), ApiError.of(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many requests. Try again in " + wait + " seconds.", req.getRequestURI()));
            return;
        }
        chain.doFilter(req, res);
    }

    private static Long currentUserId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser u ? u.id() : null;
    }
}
