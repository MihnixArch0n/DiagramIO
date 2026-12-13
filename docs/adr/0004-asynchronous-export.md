# ADR-0004: Asynchronous Diagram Export

**Date**: 2026-12-13
**Status**: proposed
**Deciders**: Phase 2 Member 2 (pending team review)

## Context

Export operations can consume request-processing resources and increase read latency.
Clients need a way to track export completion without holding an HTTP connection open.

## Decision

Accept export requests with HTTP 202 and return a job identifier.
Process JSON exports asynchronously and expose job status and download endpoints.
Validate ownership when submitting and accessing export jobs.

## Alternatives Considered

- Synchronous export: simple but blocks the request until completion.
- External message broker: durable processing but adds deployment complexity.

## Consequences

- Separates export processing from normal API requests.
- Supports polling and downloading completed results.
- Requires job retention and lifecycle management.
- In-memory jobs are not durable across application restarts.
