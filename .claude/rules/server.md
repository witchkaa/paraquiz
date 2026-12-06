---
paths:
  - "server/**"
---
# Server rules (Java)
- `dev.paraquiz.domain` imports only `java.*`. No Spring, no Jackson annotations, no I/O, no clocks other than the injected `InstantSource`.
- `dev.paraquiz.application` imports only `domain` and `java.*`; it declares ports in `application.port.in` / `application.port.out`.
- Adapters never import each other. Spring annotations only in `adapter..` and `config..`. `ArchitectureTest` enforces this.
- Every inbound WebSocket message is validated against `classpath:contract/...` JSON Schema BEFORE mapping to a record.
  Invalid → `ack { ok:false, error:"INVALID_PAYLOAD" }`; never let an exception close the socket.
- Domain errors are values (`Result` with `ErrorCode`), not exceptions.
- Tokens: `SecureRandom` 24 bytes, base64url. Compare with `MessageDigest.isEqual`.
- Integration tests: `@SpringBootTest(webEnvironment = RANDOM_PORT)` + JDK `java.net.http.WebSocket` client. Redis tests use Testcontainers.
- Compile is `-Xlint:all -Werror`: no raw types, no unchecked casts, no deprecated APIs.
