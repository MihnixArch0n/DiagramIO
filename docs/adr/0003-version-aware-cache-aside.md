# ADR-0003: Version-Aware Cache-Aside with Caffeine

**Date**: 2026-12-13
**Status**: proposed
**Deciders**: Phase 2 Member 2 (pending team review)

## Context

Public diagram reads repeatedly access large diagram payloads.
Concurrent cache misses can cause redundant database and blob-storage reads.
Share authorization and diagram revisions must remain consistent with persisted state.

## Decision

Use Caffeine as an in-process Cache-Aside cache keyed by diagram ID and version.
Use per-key atomic loading to prevent cache stampedes and invalidate entries after committed writes.
Combine share authorization and revision lookup using a lightweight JPA projection.
Retry loading when the observed version no longer matches the persisted payload.

## Alternatives Considered

- Direct database reads: simpler but repeatedly load large payloads.
- Redis distributed cache: supports multiple instances but adds infrastructure and network overhead.

## Consequences

- Reduces repeated payload loading and database round trips.
- Prevents redundant concurrent loads for the same cache key.
- Requires bounded cache memory and expiration policies.
- Local caches are not shared across application instances.
- Concurrent updates require version-aware validation.
