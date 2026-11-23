# Trace export policy

## Status

AIRI currently supports an internal, typed execution trace and an independent local audit stream. It does **not** claim OpenTelemetry or any external trace exporter support in this release.

The product must not expose a setting, capability label, or user-facing success state that suggests external export is active. Internal `ExecutionTraceGateway`, `ExecutionStatusBus`, `ExecutionTraceArchive`, and `ExecutionAuditLog` are local AIRI contracts, not OpenTelemetry implementations.

## Required contract before enabling an exporter

An external exporter may be added only after documenting and testing all of the following:

- stable trace and span identifiers plus parent/child propagation;
- the selected semantic conventions and schema version;
- sampling and bounded queue/backpressure behavior;
- retry limits and a fail-open policy that never changes local trace correctness;
- redaction and privacy classification before serialization or network transmission;
- exporter-disabled and exporter-failure behavior;
- correlation between the exported record and the local `executionId`/`actionId`.

Until that contract exists, local trace and audit persistence remain the only supported telemetry destinations. This is an explicit `not-supported` state, not an implicit or partial OpenTelemetry implementation.
