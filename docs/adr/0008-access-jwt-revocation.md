# ADR-0008: Redis Access JWT Denylist

**Date**: 2026-12-14
**Status**: proposed
**Deciders**: DiagramIO Security

## Context

Short-lived signed access JWTs previously remained usable after logout or a password change. Logout could revoke the submitted refresh token, but could not stop requests using the current access JWT. The API already uses Redis for rate limiting.

## Decision

Revoke the access JWT used for a successful logout or password change. Redis stores a SHA-256 fingerprint of the verified JWT signature with a TTL equal to the remaining lifetime. New JWTs include a unique ID so tokens issued in the same second are distinct; legacy JWTs without an ID can still be revoked. Check Redis only after verifying the JWT; fail closed with HTTP 503 on a storage failure. Keep refresh token ownership checks and rotation unchanged.

## Alternatives Considered

### Expiry Only
- **Pros**: No remote call during authentication.
- **Cons**: Logout leaves the access JWT usable until expiry.
- **Why not**: Does not provide immediate revocation.

### In-Memory Denylist
- **Pros**: Simple, fast lookup.
- **Cons**: Different replicas may disagree and restarting an instance loses revocations.
- **Why not**: The existing Redis deployment provides shared state.

## Consequences

### Positive
- The current JWT loses account access without invalidating unrelated JWTs or storing the bearer credential.

### Negative
- Each valid bearer authentication requires a Redis read. Password change and logout cross two stores and are not atomic: a failed password write can leave the JWT revoked, and a failed logout denylist write can leave the refresh token already revoked.

### Risks
- Redis data loss or eviction can remove active denylist entries. Compose uses a persistent volume with AOF and synchronous writes. Managed deployments should preserve these guarantees and keep clocks synchronized.
- Other JWTs and refresh tokens are not revoked on password change. Account-wide session revocation and refresh-token reuse detection are separate decisions.