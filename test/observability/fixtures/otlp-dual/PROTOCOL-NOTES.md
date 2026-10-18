# OTLP fixtures: current interpretation (2026-10-17)

`MANIFEST.json` preserves the original probe observations, not current protocol acceptance rules.

- `bad-unknown-field.bin` is a valid compatibility case. Official decoding must ignore its unknown field and preserve known data. Its historical “fail-closed” expectation is obsolete (79 §7.1, PRO-07).
- `bad-corrupted.bin` is also legal wire according to the official Java decoder. A one-byte mutation is not necessarily a malformed protobuf. Do not force the receiver to reject this file just because of its name.
- The three actual malformed controls are `bad-truncated.bin`, `bad-invalid-wire.hex` (field 1 with illegal wire type 7) and `bad-invalid-length.hex` (declared message length exceeds remaining bytes). Hex files are decoded to raw bytes by the runner before HTTP submission.
- Never use the same custom wire parser as both producer and oracle. Codec tests use official generated messages and independently fixed field expectations.

The existing files and provenance hashes are retained; this note does not relabel historical evidence as current platform acceptance.
