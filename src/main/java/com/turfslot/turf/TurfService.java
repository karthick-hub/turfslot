package com.turfslot.turf;

import com.turfslot.auth.AuthUser;
import com.turfslot.common.exception.NotFoundException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class TurfService {

    private final TurfRepository turfs;

    public TurfService(TurfRepository turfs) {
        this.turfs = turfs;
    }

    @Transactional
    public Turf create(AuthUser owner, TurfDtos.TurfRequest req) {
        return turfs.save(new Turf(owner.id(), req.name(), req.location(), req.basePricePerHour()));
    }

    @Transactional
    public Turf update(AuthUser owner, Long turfId, TurfDtos.TurfRequest req) {
        Turf turf = getOwned(owner, turfId);
        turf.update(req.name(), req.location(), req.basePricePerHour());
        return turf;   // dirty checking flushes the change at commit
    }

    @Transactional
    public void deactivate(AuthUser owner, Long turfId) {
        // Soft delete: past bookings still reference this turf
        getOwned(owner, turfId).deactivate();
    }

    @Transactional(readOnly = true)
    public List<Turf> listActive() {
        return turfs.findByActiveTrue();
    }

    @Transactional(readOnly = true)
    public Turf get(Long id) {
        return turfs.findById(id).orElseThrow(() -> new NotFoundException("Turf " + id + " not found"));
    }

    /** Loads a turf and checks the caller owns it. Ownership check lives in the service, not only the controller. */
    @Transactional(readOnly = true)
    public Turf getOwned(AuthUser owner, Long turfId) {
        Turf turf = get(turfId);
        if (!turf.isOwnedBy(owner.id())) {
            throw new AccessDeniedException("Not your turf");
        }
        return turf;
    }
}
