---
kind: external_dependency
name: Ktor HTTP client (multiplatform)
slug: ktor-client
category: external_dependency
category_hints:
    - sdk_real_api
scope:
    - '**'
---

### Identity & role

### Integration points
- `commonMain`: `ktor-client-core` + `ktor-client-content-negotiation` + `ktor-serialization-kotlinx-json`.
- `androidMain`: `ktor-client-okhttp`.
- `iosMain`: `ktor-client-darwin`.

### Stable usage model
- A single `HttpClientFactory` abstraction is implemented per platform so common code never references OkHttp/Darwin directly; this is the pattern to follow when adding new transports.
- JSON content negotiation is registered via the kotlinx-serialization converter.

### Notes
- Confirm exact client builder configuration (timeout, interceptors) against the implementation under `shared/src/commonMain/net`.