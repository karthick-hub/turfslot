package com.turfslot.auth;

import com.turfslot.user.Role;

/** The authenticated principal, available in controllers via @AuthenticationPrincipal. */
public record AuthUser(Long id, Role role) { }
