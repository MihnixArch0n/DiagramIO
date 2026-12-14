package com.diagramio.domain.auth;

import java.time.Instant;
import java.util.UUID;

/** Metadata of a verified access JWT, without the bearer credential. */
public record AccessToken(UUID userId, String fingerprint, Instant expiresAt) {
}