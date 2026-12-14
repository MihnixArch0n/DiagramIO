# ADR-0006: Circuit Breaker for Export Reads

**Date**: 2026-12-13
**Status**: proposed
**Deciders**: Phase 2 Member 2 (pending team review)

## Context

Repeated infrastructure failures during export reads can waste execution resources.
Business validation failures should not be treated as infrastructure outages.

## Decision

Use Resilience4j Circuit Breaker for export read operations.
Configure a count-based window of ten calls, five minimum calls,
a fifty-percent failure threshold, fifteen-second open duration,
and three permitted half-open calls.
Exclude domain exceptions from failure-rate calculation.

## Alternatives Considered

- No circuit breaker: repeated infrastructure failures continue consuming resources.
- Unlimited retries: may amplify failures and increase latency.

## Consequences

- Fails fast when the circuit is open.
- Supports controlled recovery through half-open calls.
- Requires monitoring and appropriate threshold tuning.
- Circuit state is local to the application instance.
