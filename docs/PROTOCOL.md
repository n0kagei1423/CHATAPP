# SecureChat E2EE — Binary Protocol & Security Specification

## 1. TCP Binary Packet Format (10-Byte Fixed Header)

All integer fields use **Big-Endian (Network Byte Order)**.

```text
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|         MAGIC (0x4348)        |  VERSION(0x01)|     TYPE      |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|             FLAGS             |        LENGTH (high 16)       |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|        LENGTH (low 16)        |        PAYLOAD (N bytes) ...  |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
```

- **MAGIC**: `0x4348` (ASCII `"CH"`). Detects stream desynchronization or invalid peers.
- **VERSION**: `0x01`.
- **TYPE**: 1-byte packet opcode (`0x01`–`0x54`).
- **FLAGS**: 2-byte bitmask:
  - `0x0001`: `FLAG_ENCRYPTED` (Payload carries AES-256-GCM or RSA-OAEP encrypted material).
  - `0x0002`: `FLAG_COMPRESSED`.
  - `0x0004`: `FLAG_ACK_REQUIRED`.
- **LENGTH**: 4-byte unsigned integer (`0 <= LENGTH <= 16,777,216` bytes safety guard against OOM DoS).
- **PAYLOAD**: Structured binary fields encoded via `PacketCodec.PayloadWriter` (`int32` length-prefixed UTF-8 strings, `int32` length-prefixed raw byte arrays, `int32`, `int64`, `bool`).

### Packet Opcode Table

| Range | Opcode | Name | Direction | Purpose |
| :--- | :---: | :--- | :---: | :--- |
| Auth | `0x01` | `REGISTER` | C → S | Register account (`username`, `password`) |
| Auth | `0x02` | `LOGIN` | C → S | Authenticate (`username`, `password`) |
| Auth | `0x03` | `AUTH_OK` | S → C | Auth success (`username`, `udpPort`) |
| Auth | `0x04` | `AUTH_FAIL` | S → C | Auth failure (`reason`) |
| Auth | `0x05` | `USER_LIST` | S → C | All users, online status, RSA key fingerprints |
| Auth | `0x06` | `HEARTBEAT` | C ↔ S | Keepalive ping/pong (25s interval) |
| Auth | `0x07` | `LOGOUT` | C → S | Graceful disconnect |
| E2EE | `0x10` | `PUBKEY_REGISTER` | C → S | Upload X.509 RSA-2048 Public Key |
| E2EE | `0x11` | `PUBKEY_REQ` | C → S | Request peer's RSA Public Key |
| E2EE | `0x12` | `PUBKEY_RES` | S → C | Return peer's RSA Public Key |
| E2EE | `0x13` | `SESSION_KEY_EXCHANGE` | C → S → C | RSA-OAEP encrypted 256-bit AES Session Key |
| E2EE | `0x14` | `SESSION_KEY_ACK` | C → S → C | Confirm session key installation |
| Chat | `0x20` | `CHAT_MSG` | C → S → C | AES-256-GCM encrypted 1-1 message (`iv`, `ciphertext+tag`) |
| Chat | `0x21` | `CHAT_ACK` | S → C | Delivery acknowledgment |
| Group | `0x30` | `GROUP_CREATE` | C → S | Create group with member list |
| Group | `0x31` | `GROUP_LIST` | S → C | Groups the user belongs to |
| Group | `0x32` | `GROUP_KEY_DIST` | C → S → C | RSA-OAEP encrypted AES-256 Group Room Key per member |
| Group | `0x33` | `GROUP_MSG` | C → S → C | AES-256-GCM encrypted group message |
| File | `0x40` | `FILE_OFFER` | C → S → C | File metadata (`transferId`, `fileName`, `fileSize`, `totalChunks`, `sha256`) |
| File | `0x41` | `FILE_ACCEPT` | C → S → C | Accept incoming file offer |
| File | `0x42` | `FILE_REJECT` | C → S → C | Reject incoming file offer |
| File | `0x43` | `FILE_CHUNK` | C → S → C | 64KB chunk encrypted with AES-256-GCM (`chunkIndex`, `iv`, `ciphertext`) |
| File | `0x44` | `FILE_CHUNK_ACK` | C → S → C | Sliding-window flow control ACK (`chunkIndex`) |
| File | `0x45` | `FILE_PAUSE` | C → S → C | Pause streaming |
| File | `0x46` | `FILE_RESUME` | C → S → C | Resume streaming from `resumeFromChunk` |
| File | `0x47` | `FILE_CANCEL` | C → S → C | Cancel transfer & delete `.part` file |
| File | `0x48` | `FILE_COMPLETE` | C → S → C | Signal final chunk sent -> triggers SHA-256 verification |
| Call | `0x50` | `CALL_INVITE` | C → S → C | Invite peer (`callId`, RSA-encrypted ephemeral Call AES Key) |
| Call | `0x51` | `CALL_ACCEPT` | C → S → C | Accept video call |
| Call | `0x52` | `CALL_REJECT` | C → S → C | Reject video call |
| Call | `0x53` | `CALL_END` | C → S → C | End video call & clear UDP relay state |

---

## 2. UDP Binary Media Packet Format (16-Byte Fixed Header)

```text
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|         MAGIC (0x5643)        |  MEDIA_TYPE   |  CALL_ID (hi) |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|         CALL_ID (lo)          |         FRAME_ID (hi)         |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|         FRAME_ID (lo)         |           FRAG_INDEX          |
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
|           FRAG_TOTAL          |    IV_LEN     | IV + CIPHER...|
+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
```

- **MAGIC**: `0x5643` (ASCII `"VC"`).
- **MEDIA_TYPE**: `0x01` = Video JPEG Fragment, `0x02` = Audio PCM (16kHz 16-bit mono, 20ms), `0x03` = UDP Endpoint Registration.
- **MTU Safety**: Max plaintext fragment is `1050 bytes` (+ 12B IV + 16B GCM Tag + 16B Header = `1094 bytes` < 1500B Ethernet MTU).

---

## 3. Cryptographic Primitives

1. **Identity & Key Exchange**: `RSA-2048` with `RSA/ECB/OAEPWithSHA-256AndMGF1Padding`.
2. **Authenticated Encryption (AEAD)**: `AES-256-GCM` (`AES/GCM/NoPadding`, 96-bit random IV per packet/chunk/media fragment, 128-bit authentication tag).
3. **Password Storage (SQLite)**: `PBKDF2WithHmacSHA256` (65,536 iterations, 16-byte random salt).
4. **File Integrity**: Streaming `SHA-256` over 64KB chunks (constant RAM usage < 2 MB for multi-GB files).
