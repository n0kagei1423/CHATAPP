# TÀI LIỆU THIẾT KẾ HỆ THỐNG & HƯỚNG DẪN SỬ DỤNG
## Đề tài: Ứng dụng Chat nội bộ tích hợp Mã hóa đầu cuối (E2EE), Truyền file lớn & Gọi Video (SecureChat E2EE)

---

## PHẦN 1: BẢNG CÔNG NGHỆ & THƯ VIỆN SỬ DỤNG

| STT | Hạng mục | Công nghệ / Thư viện | Phiên bản | Vai trò & Lý do lựa chọn |
| :-: | :--- | :--- | :---: | :--- |
| 1 | **Ngôn ngữ & Runtime** | Java SE (JDK 21 LTS) | 21.0.4 | Ổn định, hỗ trợ đa luồng mạnh mẽ, thư viện mạng (`java.net`) và mật mã (`javax.crypto`) tích hợp sẵn chuẩn công nghiệp. |
| 2 | **Giao thức mạng (Control/Data)** | Java TCP Socket (`ServerSocket`, `Socket`) | Built-in | Đảm bảo độ tin cậy, đúng thứ tự gói tin cho xác thực, trao đổi khóa, tin nhắn chat, truyền file lớn và báo hiệu cuộc gọi (Call Signaling). |
| 3 | **Giao thức mạng (Media)** | Java UDP Socket (`DatagramSocket`, `DatagramPacket`) | Built-in | Độ trễ thấp (low-latency), không bị nghẽn đầu hàng (Head-of-Line Blocking) — phù hợp truyền Video & Audio thời gian thực. |
| 4 | **Mã hóa bất đối xứng** | `RSA/ECB/OAEPWithSHA-256AndMGF1Padding` (JCA/JCE) | 2048-bit | Trao đổi khóa phiên AES (1-1), khóa phòng (Group) và khóa cuộc gọi (Call Key) an toàn; chuẩn OAEP chống tấn công chọn bản mã (CCA). |
| 5 | **Mã hóa đối xứng (AEAD)** | `AES/GCM/NoPadding` (JCA/JCE) | 256-bit | Mã hóa toàn bộ nội dung tin nhắn, từng mảnh file 64KB và gói tin Video/Audio. Chế độ **GCM (AEAD)** dùng IV 96-bit ngẫu nhiên + Auth Tag 128-bit giúp **vừa bảo mật vừa chống giả mạo/sửa đổi dữ liệu**. |
| 6 | **Băm mật khẩu & Toàn vẹn file** | `PBKDF2WithHmacSHA256` & `SHA-256` | Built-in | PBKDF2 (65.536 vòng + Salt 16 bytes) chống tấn công từ điển/Rainbow Table. SHA-256 streaming kiểm tra toàn vẹn file sau khi ghép mảnh. |
| 7 | **Giao diện người dùng (GUI)** | Java Swing + **FlatLaf Dark Theme** | 3.5.4 | Giao diện tối hiện đại (tương tự Discord/Telegram), nhẹ, không phát sinh lỗi `module-path`/DLL nền tảng như JavaFX trên JDK 21. |
| 8 | **Cơ sở dữ liệu** | **SQLite** (`org.xerial:sqlite-jdbc`) | 3.47.1.0 | CSDL nhúng không cần cài server ngoài, lưu tài khoản (password hash), RSA Public Key và thông tin nhóm chat. |
| 9 | **Thu hình ảnh (Video Call)** | `webcam-capture` (Sarxos) + `java.awt.Robot` + `ImageIO` (JPEG) | 0.3.12 | Hỗ trợ linh hoạt 3 nguồn video: **Webcam thật**, **Chia sẻ màn hình (Screen Share)** và **Camera ảo (Virtual Cam)** để dễ demo 2 Client trên 1 máy. |
| 10 | **Thu/Phát âm thanh (Audio)** | Java Sound API (`javax.sound.sampled`) | Built-in | Thu micro (`TargetDataLine`) và phát loa (`SourceDataLine`) chuẩn PCM 16kHz, 16-bit, mono (khung 20ms = 640 bytes). |
| 11 | **Quản lý dự án & Build** | Maven (`pom.xml`) + PowerShell (`build.ps1`) | — | Tương thích mở trực tiếp trên IntelliJ IDEA / Eclipse / VS Code, đồng thời có script tự tải thư viện & biên dịch trực tiếp bằng `javac 21`. |

---

## PHẦN 2: KIẾN TRÚC TỔNG THỂ & NGUYÊN TẮC ZERO-KNOWLEDGE

### 2.1. Sơ đồ kiến trúc hệ thống (Client - Server Relay)

```mermaid
flowchart LR
    subgraph ClientA["Client A (Swing + FlatLaf)"]
        UI_A["UI: MainFrame / VideoCallDialog"]
        E2EE_A["E2EEManager\n(RSA-2048 + AES-256-GCM)"]
        FILE_A["FileTransferManager\n(64KB Chunking + SHA-256)"]
        MEDIA_A["MediaCallManager\n(Cam/Screen/Mic + UDP)"]
    end

    subgraph Server["ChatServer (Zero-Knowledge Relay)"]
        TCP_S["TCP ServerSocket (Port 9000)\nClientHandler ThreadPool"]
        UDP_S["UdpMediaRelay (Port 9001)\nDatagramSocket"]
        DB[("SQLite (data/server.db)\nusers, public_keys, groups")]
    end

    subgraph ClientB["Client B (Swing + FlatLaf)"]
        UI_B["UI: MainFrame / VideoCallDialog"]
        E2EE_B["E2EEManager\n(RSA-2048 + AES-256-GCM)"]
        FILE_B["FileTransferManager\n(64KB Chunking + SHA-256)"]
        MEDIA_B["MediaCallManager\n(Renderer/Speaker + UDP)"]
    end

    ClientA <-->|"TCP Binary Protocol\n(Chỉ truyền bản mã)"| TCP_S
    TCP_S <-->|"TCP Binary Protocol\n(Chỉ truyền bản mã)"| ClientB
    TCP_S <--> DB

    MEDIA_A <-->|"UDP Encrypted Media\n(Video Frags + PCM Audio)"| UDP_S
    UDP_S <-->|"UDP Encrypted Media\n(Video Frags + PCM Audio)"| MEDIA_B
```

### 2.2. Nguyên tắc Zero-Knowledge Server (Điểm ăn điểm bảo mật)
- Server **chỉ đóng vai trò trung gian định tuyến (Relay)** và quản lý danh bạ khóa công khai (Public Key Directory).
- Khóa riêng (`PrivateKey`) chỉ được sinh ra và lưu cục bộ trên máy Client (`data/keys/<username>.priv`), **không bao giờ rời khỏi máy người dùng**.
- Mọi nội dung nhạy cảm (tin nhắn 1-1, tin nhắn nhóm, mảnh dữ liệu file, khung hình video, âm thanh) đều được mã hóa bằng **AES-256-GCM** trước khi đẩy xuống Socket. Nếu kẻ tấn công chặn bắt gói tin (Wireshark/MITM) hoặc chiếm quyền Server, dữ liệu thu được chỉ là chuỗi byte mã hóa vô nghĩa.

### 2.3. Cấu trúc mã nguồn dự án

| Package / Thư mục | Các lớp chính | Chức năng |
| :--- | :--- | :--- |
| `com.chatapp.common.crypto` | `CryptoUtils` | RSA-2048 OAEP, AES-256-GCM, PBKDF2-HMAC-SHA256, SHA-256 streaming, tạo Fingerprint khóa. |
| `com.chatapp.common.protocol` | `Packet`, `PacketType`, `PacketCodec`, `UdpMediaPacket` | Định nghĩa cấu trúc gói tin nhị phân TCP (10B header) và UDP (16B header), bộ đọc/ghi `PayloadWriter`/`PayloadReader`. |
| `com.chatapp.common.model` | `UserInfo`, `GroupInfo`, `FileTransferMeta` | Các đối tượng dữ liệu dùng chung giữa Client và Server. |
| `com.chatapp.server` | `ChatServer`, `ClientHandler`, `DatabaseManager`, `UdpMediaRelay` | Lắng nghe TCP/UDP, quản lý phiên online, xác thực SQLite, chuyển tiếp bản mã và media UDP. |
| `com.chatapp.client.net` | `NetworkClient`, `E2EEManager`, `FileTransferManager`, `MediaCallManager` | Kết nối TCP + Heartbeat, quản lý khóa E2EE, truyền/nhận file chunking, thu/phát Video & Audio UDP. |
| `com.chatapp.client.ui` | `LoginDialog`, `MainFrame`, `FileTransferPanel`, `VideoCallDialog` | Giao diện đăng nhập, cửa sổ chat chính, thanh tiến trình file, cửa sổ gọi video PiP. |

---

## PHẦN 3: ĐẶC TẢ GIAO THỨC GÓI TIN NHỊ PHÂN (PACKET PROTOCOL)

### 3.1. Giao thức TCP (Header cố định 10 bytes + Payload động)

Sử dụng thứ tự byte mạng **Big-Endian** qua `DataInputStream` / `DataOutputStream`.

| Thứ tự byte | Trường | Kích thước | Giá trị / Ý nghĩa |
| :---: | :--- | :---: | :--- |
| `0..1` | `MAGIC` | 2 bytes | `0x4348` (ký tự `"CH"`) — nhận diện khung gói tin hợp lệ, phát hiện lỗi đồng bộ luồng TCP. |
| `2` | `VERSION` | 1 byte | `0x01` — phiên bản giao thức, hỗ trợ nâng cấp về sau. |
| `3` | `TYPE` | 1 byte | Mã loại gói tin (`0x01` – `0x54`). |
| `4..5` | `FLAGS` | 2 bytes | Cờ bitmask: `0x0001` = Encrypted, `0x0002` = Compressed, `0x0004` = ACK Required. |
| `6..9` | `LENGTH` | 4 bytes | Độ dài chính xác (bytes) của `PAYLOAD` (giới hạn tối đa **16 MB** để chống tấn công tràn bộ nhớ DoS). |
| `10..10+N-1` | `PAYLOAD` | `N` bytes | Dữ liệu nhị phân đóng gói tuần tự (không dùng Base64 giúp **tiết kiệm ~33% băng thông**). |

**Giải quyết bài toán TCP Stream Framing (Dính gói / Cắt gói):**
Vì TCP là giao thức hướng luồng byte (byte-stream), một lệnh `read()` có thể nhận nửa gói hoặc 2 gói dính nhau. Bằng cách đọc cố định 10 bytes Header trước để lấy `LENGTH`, sau đó gọi `DataInputStream.readFully(new byte[LENGTH])`, ứng dụng tách chính xác 100% ranh giới từng gói tin.

#### Bảng mã `TYPE` đầy đủ

| Nhóm chức năng | Mã Hex | Tên gói tin | Hướng truyền | Nội dung Payload chính |
| :--- | :---: | :--- | :---: | :--- |
| **Xác thực & Trạng thái** | `0x01` / `0x02` | `REGISTER` / `LOGIN` | C → S | `username`, `password` |
| | `0x03` / `0x04` | `AUTH_OK` / `AUTH_FAIL` | S → C | `username`, `udpPort` / `errorReason` |
| | `0x05` / `0x06` | `USER_LIST` / `HEARTBEAT` | S ↔ C | Danh sách user + trạng thái online + RSA Fingerprint / Ping giữ kết nối 25s |
| **Trao đổi khóa E2EE** | `0x10` | `PUBKEY_REGISTER` | C → S | `x509PublicKeyBytes` |
| | `0x11` / `0x12` | `PUBKEY_REQ` / `PUBKEY_RES` | C ↔ S | `targetUsername` / `x509PublicKeyBytes` |
| | `0x13` / `0x14` | `SESSION_KEY_EXCHANGE` / `ACK` | C → S → C | `peer`, `RSA_OAEP(AES_256_Key)` |
| **Chat 1-1** | `0x20` / `0x21` | `CHAT_MSG` / `CHAT_ACK` | C → S → C | `peer`, `msgId`, `timestamp`, `iv(12B)`, `ciphertext+tag` |
| **Chat Nhóm** | `0x30` / `0x31` | `GROUP_CREATE` / `GROUP_LIST` | C ↔ S | `groupName`, `members[]` / danh sách nhóm |
| | `0x32` | `GROUP_KEY_DIST` | C → S → C | `groupId`, `targetMember`, `RSA_OAEP(Room_AES_Key)` |
| | `0x33` | `GROUP_MSG` | C → S → C | `groupId`, `sender`, `msgId`, `ts`, `iv`, `ciphertext+tag` |
| **Truyền File Lớn** | `0x40` / `0x41` / `0x42` | `FILE_OFFER` / `ACCEPT` / `REJECT` | C → S → C | `transferId`, `fileName`, `fileSize`, `totalChunks`, `sha256` |
| | `0x43` / `0x44` | `FILE_CHUNK` / `FILE_CHUNK_ACK` | C → S → C | `transferId`, `chunkIndex`, `iv`, `AES_GCM(64KB_chunk)` |
| | `0x45` / `0x46` / `0x47` | `FILE_PAUSE` / `RESUME` / `CANCEL` | C → S → C | `transferId`, (`resumeFromChunk`) |
| | `0x48` | `FILE_COMPLETE` | C → S → C | `transferId` (kích hoạt kiểm tra SHA-256) |
| **Báo hiệu Video Call** | `0x50` / `0x51` / `0x52` / `0x53` | `CALL_INVITE` / `ACCEPT` / `REJECT` / `END` | C → S → C | `peer`, `callId`, `RSA_OAEP(Call_AES_Key)` |

---

### 3.2. Giao thức UDP cho Video & Audio (Header cố định 16 bytes)

| Thứ tự byte | Trường | Kích thước | Ý nghĩa |
| :---: | :--- | :---: | :--- |
| `0..1` | `MAGIC` | 2 bytes | `0x5643` (ký tự `"VC"`). |
| `2` | `MEDIA_TYPE` | 1 byte | `0x01` = Video Fragment, `0x02` = Audio PCM, `0x03` = Đăng ký endpoint UDP. |
| `3..6` | `CALL_ID` | 4 bytes | Mã định danh phiên gọi (để UDP Relay biết chuyển tiếp cho ai). |
| `7..10` | `FRAME_ID` | 4 bytes | Số thứ tự khung hình / gói âm thanh tăng dần (bỏ qua khung cũ đến muộn). |
| `11..12` | `FRAG_INDEX` | 2 bytes | Chỉ số mảnh hiện tại (`0 .. FRAG_TOTAL - 1`). |
| `13..14` | `FRAG_TOTAL` | 2 bytes | Tổng số mảnh của khung hình (`1` đối với Audio). |
| `15` | `IV_LEN` | 1 byte | Độ dài vector khởi tạo AES-GCM (`12` bytes). |
| `16..end` | `IV + CIPHER` | ≤ 1078 bytes | `IV (12B) + Ciphertext (≤ 1050B) + GCM AuthTag (16B)`. |

**Tại sao chọn kích thước mảnh tối đa 1050 bytes?**
Tổng kích thước 1 gói UDP = `16B (Header) + 12B (IV) + 1050B (Data) + 16B (GCM Tag) = 1094 bytes`, cộng thêm IP/UDP header (28B) là `1122 bytes` — **nhỏ hơn hoàn toàn ngưỡng MTU chuẩn Ethernet (1500 bytes)**, tránh phân mảnh ở tầng IP (IP Fragmentation) giúp giảm tỷ lệ rớt khung hình.

---

## PHẦN 4: CƠ CHẾ HOẠT ĐỘNG CHI TIẾT TỪNG TÍNH NĂNG

### 4.1. Luồng đăng ký, đăng nhập & quản lý khóa định danh
1. Khi người dùng bấm **Register**, Client gửi `REGISTER(username, password)`. Server băm mật khẩu bằng **PBKDF2-HMAC-SHA256** (kèm Salt ngẫu nhiên 16 bytes) và lưu vào bảng `users` trong SQLite (`data/server.db`).
2. Sau khi nhận `AUTH_OK`, Client tự động kiểm tra thư mục `data/keys/`:
   - Nếu chưa có khóa, sinh mới cặp khóa **RSA-2048** (`<username>.pub` và `<username>.priv`).
   - Nếu đã có, nạp lại để giữ nguyên mã định danh (Fingerprint).
3. Client gửi `PUBKEY_REGISTER` đưa khóa công khai lên Server. Server tính toán **Fingerprint** (8 bytes đầu của `SHA-256(PublicKey)`, dạng `AB:CD:EF:...`) và phát danh sách `USER_LIST` cho toàn bộ người dùng.

### 4.2. Cơ chế Mã hóa đầu cuối (E2EE) cho Chat 1-1 & Chat Nhóm

```mermaid
sequenceDiagram
    participant A as Alice (Client A)
    participant S as ChatServer (Relay)
    participant B as Bob (Client B)

    A->>S: PUBKEY_REQ (target="bob")
    S->>A: PUBKEY_RES (PubKey_Bob)
    Note over A: 1. Sinh ngẫu nhiên AES-256 Session Key (K_AB)<br/>2. Mã hóa K_AB bằng RSA-OAEP(PubKey_Bob)
    A->>S: SESSION_KEY_EXCHANGE (to="bob", Enc(K_AB))
    S->>B: SESSION_KEY_EXCHANGE (from="alice", Enc(K_AB))
    Note over B: 3. Giải mã K_AB bằng PrivKey_Bob
    B->>S: SESSION_KEY_ACK (to="alice")
    S->>A: SESSION_KEY_ACK (from="bob")
    Note over A,B: Kênh E2EE hoàn tất! Mọi tin nhắn & file mã hóa AES-256-GCM(K_AB)
    A->>S: CHAT_MSG (IV 12B + Ciphertext + Tag 16B)
    S->>B: CHAT_MSG (IV 12B + Ciphertext + Tag 16B)
    Note over B: Giải mã bằng K_AB & kiểm tra GCM Auth Tag
```

- **Tại sao kết hợp RSA + AES (Hybrid Encryption)?**
  - RSA-2048 rất chậm và chỉ mã hóa được tối đa ~190 bytes (với OAEP-SHA256), nên chỉ dùng để trao đổi **Khóa phiên AES-256 (32 bytes)**.
  - AES-256-GCM cực nhanh (hỗ trợ tập lệnh phần cứng AES-NI trên CPU), mã hóa được dữ liệu dung lượng không giới hạn, mỗi gói tin/mảnh file đều dùng một **IV 96-bit ngẫu nhiên mới** để đảm bảo 2 tin nhắn giống hệt nhau vẫn cho ra 2 bản mã hoàn toàn khác nhau.
- **Đối với Chat Nhóm (Group Chat):**
  - Người tạo nhóm sinh ngẫu nhiên 1 **Room Key (AES-256)**.
  - Client lấy Public Key từng thành viên trong nhóm, mã hóa Room Key riêng cho từng người bằng RSA-2048 và gửi qua `GROUP_KEY_DIST`.
  - Khi gửi tin nhắn nhóm (`GROUP_MSG`), Client chỉ cần mã hóa 1 lần bằng Room Key, Server chuyển tiếp bản mã đến mọi thành viên trong nhóm.

### 4.3. Cơ chế Truyền File Lớn không tràn RAM (64KB Chunking + Sliding Window)

```mermaid
flowchart TD
    A["1. Chọn file (VD: 500 MB)"] --> B["2. Tính SHA-256 dạng Streaming\n(Buffer 64KB, không nạp file vào RAM)"]
    B --> C["3. Gửi FILE_OFFER\n(tên, dung lượng, tổng số chunk, SHA-256)"]
    C --> D{"4. Bên nhận\nchấp nhận?"}
    D -- "Từ chối" --> E["Gửi FILE_REJECT -> Hủy"]
    D -- "Đồng ý (FILE_ACCEPT)" --> F["5. Vòng lặp đọc RandomAccessFile\nđúng 64KB/lần -> Mã hóa AES-256-GCM"]
    F --> G["6. Gửi FILE_CHUNK\n(Cửa sổ trượt tối đa 8 chunk = 512KB)"]
    G --> H["7. Bên nhận giải mã -> Ghi đĩa .part\n-> Trả FILE_CHUNK_ACK & cập nhật Progress Bar"]
    H --> I{"Còn chunk?"}
    I -- "Có (hoặc Pause/Resume)" --> F
    I -- "Hết (FILE_COMPLETE)" --> J["8. Tính lại SHA-256 file .part\nKhớp -> Đổi tên file hoàn chỉnh!"]
```

- **Giải quyết lỗi `OutOfMemoryError`**: Thay vì `Files.readAllBytes()`, cả bên gửi và bên nhận đều dùng `RandomAccessFile` đọc/ghi từng khối **64 KB**. Mức RAM tiêu thụ luôn giữ ổn định **< 2 MB** kể cả khi truyền file vài trăm MB hoặc nhiều GB.
- **Kiểm soát luồng Sliding Window (`MAX_IN_FLIGHT = 8` chunks)**: Bên gửi chỉ gửi trước tối đa 8 mảnh (512 KB) rồi chờ `FILE_CHUNK_ACK` từ bên nhận, giúp đường truyền TCP không bị bão hòa và người dùng vẫn chat bình thường trong lúc đang gửi file lớn.
- **Tạm dừng / Tiếp tục / Hủy**:
  - **Pause**: Giữ nguyên con trỏ `nextChunkToSend`.
  - **Resume**: Bên nhận báo `resumeFromChunk`, bên gửi `seek(chunkIndex * 65536L)` và truyền tiếp.
  - **Cancel**: Đóng file và xóa file tạm `.part`.

### 4.4. Cơ chế Gọi Video & Audio mã hóa qua UDP
1. **Báo hiệu qua TCP (Signaling)**: Người gọi sinh ngẫu nhiên `callId` và `Call AES-256 Key`, mã hóa `Call Key` bằng RSA Public Key của đối phương và gửi `CALL_INVITE`. Khi đối phương bấm đồng ý (`CALL_ACCEPT`), cả 2 bên cùng có `Call AES Key`.
2. **Đăng ký UDP Relay**: Cả 2 Client mở `DatagramSocket` và gửi gói `MEDIA_REGISTER(callId)` lên Server UDP Port `9001` để Server ghi nhận cặp `(IP, Port)` của 2 bên.
3. **Luồng Video (15 FPS, 480×360)**:
   - Chụp ảnh từ **Webcam thật** / **Màn hình (`Robot`)** / **Virtual Camera**, nén JPEG (chất lượng 60%, ~10–25 KB/frame).
   - Cắt mảng byte JPEG thành các mảnh ≤ 1050 bytes, mã hóa từng mảnh bằng **AES-256-GCM**, đóng gói `UdpMediaPacket` gửi qua UDP.
   - Bên nhận giải mã từng mảnh, ghép lại trong bộ đệm giới hạn 6 frame gần nhất (LRU Cache), giải mã JPEG và vẽ lên `VideoCanvas` (kèm cửa sổ **Picture-in-Picture** góc dưới phải).
4. **Luồng Audio (16kHz, 16-bit, Mono)**:
   - Thu âm thanh 20ms/gói (640 bytes PCM), mã hóa AES-256-GCM gửi UDP, bên nhận giải mã và phát trực tiếp ra loa.

---

## PHẦN 5: HƯỚNG DẪN CÀI ĐẶT, SỬ DỤNG & KỊCH BẢN DEMO

### 5.1. Yêu cầu môi trường
- **Java Development Kit (JDK) 21** trở lên (đã cài sẵn trên máy).
- Hệ điều hành Windows (hoặc Linux/macOS nếu chạy qua Maven `pom.xml`).

### 5.2. Biên dịch và Khởi chạy
Mở PowerShell tại thư mục dự án `d:\LAP TRINH MANG\CHATAPP`:

1. **Biên dịch (chỉ cần chạy lần đầu hoặc sau khi sửa code)**:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\build.ps1
   ```
   *(Script tự động tải các thư viện `FlatLaf`, `sqlite-jdbc`, `slf4j`, `webcam-capture` vào `lib/` và biên dịch ra `target/classes`).*

2. **Chạy Server** (mặc định TCP `9000`, UDP `9001`):
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\run-server.ps1
   ```

3. **Chạy nhiều Client để demo** (mở 2–3 cửa sổ PowerShell riêng):
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\run-client.ps1
   ```
   *(Nếu demo trên 2 máy tính khác nhau trong cùng mạng LAN/Wi-Fi, chỉ cần nhập IP LAN của máy chạy Server vào ô **Server** trên cửa sổ Login, ví dụ `192.168.1.15`).*

### 5.3. Kịch bản Demo khi bảo vệ đồ án (5 bước ăn điểm)
1. **Đăng ký & Xác thực**: Mở 2 Client, đăng ký tài khoản `alice` và `bob`. Quan sát thanh bên trái hiển thị trạng thái online (`●`) và mã vân tay khóa RSA-2048 (`RSA: XX:XX:...`).
2. **Chat 1-1 E2EE**:
   - Bên `alice` click vào `bob` → hệ thống tự động thực hiện bắt tay **RSA-2048 → AES-256-GCM** và hiển thị thông báo trên khung chat + badge `🔒 E2EE Active`.
   - Bấm nút **🔑 Keys** để giảng viên xem Fingerprint khóa công khai của 2 bên.
   - Nhắn tin qua lại (hỗ trợ đầy đủ tiếng Việt UTF-8).
3. **Truyền File Lớn (Chunking + Progress Bar + Pause/Resume)**:
   - Bấm **📎 File**, chọn một file dung lượng lớn (ví dụ 100 MB – 500 MB).
   - Bên `bob` bấm **Yes** để nhận file (lưu vào `downloads/bob/`).
   - Cho giảng viên xem **Progress Bar**, tốc độ `MB/s`, bấm **Pause** rồi **Resume** giữa chừng; khi xong hiển thị màu xanh lá `Saved & SHA-256 verified`.
4. **Chat Nhóm E2EE**:
   - Bấm **+ Create Group**, đặt tên nhóm và chọn thành viên → hệ thống tự phân phối **Room Key (AES-256)** mã hóa RSA cho từng thành viên và nhắn tin nhóm bình thường.
5. **Gọi Video & Audio qua UDP**:
   - Chọn `bob`, bấm **📹 Video Call** → bên `bob` bấm **Yes**.
   - Nếu test trên cùng 1 laptop: 1 máy dùng **Webcam**, máy kia tự động chuyển sang **Virtual Cam** hoặc bấm đổi sang **Screen Share** trong combobox `Source` để cả 2 bên đều thấy hình ảnh truyền trực tiếp qua UDP mã hóa AES-256-GCM.

### 5.4. Gợi ý trả lời nhanh các câu hỏi hay gặp khi bảo vệ
- **Hỏi: Tại sao không dùng RSA mã hóa trực tiếp tin nhắn và file?**
  - *Trả lời:* RSA chậm hơn AES hàng trăm lần và bị giới hạn kích thước khối dữ liệu (~190 bytes với RSA-2048 OAEP). Dùng mô hình lai (Hybrid): RSA trao đổi khóa phiên AES-256, sau đó AES-256-GCM mã hóa toàn bộ dữ liệu lớn.
- **Hỏi: Tại sao chọn AES-GCM thay vì AES-ECB hay AES-CBC?**
  - *Trả lời:* ECB làm lộ mẫu dữ liệu; CBC chỉ bảo mật mà không chống sửa đổi gói tin (dễ dính tấn công Padding Oracle). **AES-GCM là chuẩn AEAD** (Authenticated Encryption with Associated Data), kèm Auth Tag 128-bit tự động phát hiện ngay cả khi chỉ 1 bit bản mã bị sửa.
- **Hỏi: Tại sao gửi file lớn mấy trăm MB không bị OutOfMemory?**
  - *Trả lời:* Sử dụng cơ chế **Streaming Chunking 64 KB** với `RandomAccessFile`, đọc từng mảnh → mã hóa → gửi → giải phóng bộ đệm; đồng thời dùng **Sliding Window (tối đa 8 chunks in-flight)** kiểm soát luồng và tính SHA-256 dạng streaming.
- **Hỏi: Tại sao Chat/File dùng TCP còn Video/Audio dùng UDP?**
  - *Trả lời:* Tin nhắn và file đòi hỏi chính xác 100% từng byte nên bắt buộc dùng TCP. Video/Audio ưu tiên thời gian thực (real-time), nếu rớt 1 gói UDP thì bỏ qua khung cũ và vẽ khung mới luôn, không bị đứng hình chờ truyền lại như TCP.
