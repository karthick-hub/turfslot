package com.turfslot.audit;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;

/**
 * Who did what, when. Written in the SAME transaction as the change (MANDATORY), so the log can
 * never claim something happened that was rolled back, and nothing commits without its log row.
 * Answers support questions like "why was I charged?" and "who cancelled this?".
 */
@Service
public class AuditService {

    public enum Entity { BOOKING, PAYMENT, PARTICIPANT }

    private final AuditRepository repo;
    private final Clock clock;

    public AuditService(AuditRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    /** actorId null = done by the system (a scheduled job). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Long actorId, String action, Entity entity, Long entityId, String details) {
        repo.save(new AuditLog(actorId, action, entity.name(), entityId, details, clock.instant()));
    }

    @Transactional(readOnly = true)
    public List<AuditLog> history(Entity entity, Long entityId) {
        return repo.findByEntityTypeAndEntityIdOrderById(entity.name(), entityId);
    }

    /** ADMIN accounts are created directly in the DB (they can't self-register). */
    @RestController
    static class AuditController {
        private final AuditService service;

        AuditController(AuditService service) { this.service = service; }

        @GetMapping("/api/admin/audit")
        @PreAuthorize("hasRole('ADMIN')")
        List<AuditLog> history(@RequestParam Entity entity, @RequestParam Long id) {
            return service.history(entity, id);
        }
    }
}
