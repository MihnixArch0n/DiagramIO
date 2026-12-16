# ADR-0009: HTTP ETag and Conditional Requests

**Date**: 2026-12-15  
**Status**: accepted  
**Deciders**: Member 1 (Data & Storage Architecture), DiagramIO Team  

## Context

In Phase 1, optimistic locking on `PUT /api/v1/diagrams/{id}` relied solely on a mandatory `version` field inside the JSON body (`409 Conflict`). In Phase 2, diagram payloads (up to 2 MB) were offloaded to external `BlobStoragePort` files via the Claim-Check pattern ([ADR-0001](0001-claim-check-diagram-storage.md)). Repeated `GET /api/v1/diagrams/{id}` calls for unchanged diagrams still hydrate the full blob from storage/cache and serialize up to 2 MB of JSON over the network, and standard HTTP clients cannot use `If-Match` preconditions on `PUT`.

## Decision

We adopt lean **HTTP ETag and Conditional Requests** scoped to the core diagram endpoints (`POST /api/v1/diagrams`, `GET /api/v1/diagrams/{id}`, `PUT /api/v1/diagrams/{id}`), keeping all HTTP semantics inside `com.diagramio.api`:

1. **Strong ETag (`"v{version}"`)**: Returned on `POST` (`201`), `GET` (`200`/`304`), and `PUT` (`200`).
2. **Metadata-First `If-None-Match` → `304 Not Modified`**: `GET /api/v1/diagrams/{id}` checks existence (`404`) and authorization (`401`/`403`) via `DiagramQueryService.getDiagramMetadataById` (reusing `DiagramAccess.requireMetadata` without loading the 2 MB blob) and returns `304` when `If-None-Match` matches. Responses emit `Cache-Control: no-cache, private` and `Vary: Authorization, X-Share-Token` so revoked links/permissions take effect immediately.
3. **Backward-Compatible `If-Match` → `412 Precondition Failed`**: `PUT /api/v1/diagrams/{id}` accepts either `If-Match: "v{version}"` (mapping stale `OptimisticLockConflictException` to `412` via `ResponseStatusException`) or legacy body `version` (`409`). All parsing lives in the minimal `ETags` helper with zero changes to `infrastructure/` or `DiagramCommandService`.

## Alternatives Considered

### Alternative 1: Spring `ShallowEtagHeaderFilter`
- **Pros**: Zero controller changes.
- **Cons**: Executes *after* rendering the full 2 MB JSON response, defeating Claim-Check blob I/O avoidance, and does not support `If-Match` on `PUT`.
- **Why not**: Wastes I/O and CPU on every `304` response.

### Alternative 2: Breaking Removal of Body `version` / Full Multi-Endpoint RFC 9110 Parser
- **Pros**: Single version mechanism on `PUT` or uniform headers across `versions`/`shares`/`DELETE`.
- **Cons**: Removing body `version` breaks Phase 1 clients and E2E tests; adding custom parsers and repository changes across secondary endpoints (`versions`, `shares`, `DELETE`) multiplies code size without improving the hot-path blob read bottleneck.
- **Why not**: Focusing on `POST`/`GET`/`PUT /api/v1/diagrams` delivers the full Claim-Check I/O win with minimal code and zero infrastructure churn.

## Consequences

### Positive
- Eliminates up to 2 MB Claim-Check blob reads and JSON transfer on unchanged `GET /api/v1/diagrams/{id}` requests (`304 Not Modified`).
- Enables standard HTTP `If-Match` (`412`) optimistic locking while preserving 100% backward compatibility with JSON body `version` (`409`).
- Zero changes to `infrastructure/`, `GlobalExceptionHandler`, `DiagramCommandService`, `ShareService`, or `DiagramVersionService`.

### Negative
- Conditional `GET` with a stale `If-None-Match` executes one extra lightweight metadata check before reading the full diagram.

### Risks
- **Nginx `gzip on` Weakening Strong ETags**: Reverse-proxy compression converts `"v1"` into `W/"v1"`. `ETags.matchesIfNoneMatch` strips `W/` so `304` revalidation still works behind gzip, while `If-Match` continues requiring strong `"v{version}"` tags per RFC 9110.
