package com.turfslot.turf;

import com.turfslot.auth.AuthUser;
import com.turfslot.turf.TurfDtos.TurfRequest;
import com.turfslot.turf.TurfDtos.TurfResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/turfs")
public class TurfController {

    private final TurfService service;

    public TurfController(TurfService service) {
        this.service = service;
    }

    @GetMapping
    public List<TurfResponse> list() {
        return service.listActive().stream().map(TurfResponse::from).toList();
    }

    @GetMapping("/{id}")
    public TurfResponse get(@PathVariable Long id) {
        return TurfResponse.from(service.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('TURF_OWNER')")
    public TurfResponse create(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody TurfRequest req) {
        return TurfResponse.from(service.create(user, req));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('TURF_OWNER')")
    public TurfResponse update(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                               @Valid @RequestBody TurfRequest req) {
        return TurfResponse.from(service.update(user, id, req));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('TURF_OWNER')")
    public void deactivate(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        service.deactivate(user, id);
    }
}
