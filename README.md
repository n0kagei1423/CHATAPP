# SecureChat E2EE — Tài Liệu Kiến Trúc, Công Nghệ & Hướng Dẫn Chạy Dự Án

**SecureChat E2EE** là ứng dụng nhắn tin Desktop nội bộ/LAN có kiến trúc **Zero-Knowledge End-to-End Encryption (E2EE)**. Server chỉ đóng vai trò xác thực tài khoản và định tuyến (relay) các gói tin đã mã hóa — hoàn toàn không nắm giữ khóa bí mật (Private Key), khóa phiên (Session Key) hay nội dung rõ (plaintext) của người dùng.

---

## 1. Công Nghệ & Thư Viện Sử Dụng

### Nền tảng & API cốt lõi
| Thành phần | Công nghệ / Phiên bản | Vai trò trong dự án |
| :--- | :--- | :--- |
| **Ngôn ngữ & Runtime** | **Java 21 (JDK 21)** | Sử dụng cú pháp hiện đại (`record`, `switch` expression, `HexFormat`, `CompletableFuture`, `ConcurrentHashMap`). |
| **Giao diện Desktop** | **Java Swing** + **FlatLaf `3.5.4`** | Giao diện 3 cột phong cách **Telegram Desktop (Night Mode)** (`TelegramTheme`), kết hợp bộ icon vector `Graphics2D` (`TelegramIcons`) không phụ thuộc emoji hệ thống. |
| **Mạng (Networking)** | **Java Socket (TCP) & DatagramSocket (UDP)** | Giao thức nhị phân tự thiết kế: TCP (cổng `9000`) cho chat/file/signaling và UDP (cổng `9001`) cho video/audio call. |
| **Mật mã học (Crypto)** | **Java JCA / JCE** (`javax.crypto`, `java.security`) | Mã hóa bất đối xứng RSA-2048 OAEP, mã hóa đối xứng xác thực AES-256-GCM, băm mật khẩu PBKDF2-SHA256, kiểm tra toàn vẹn SHA-256. |
| **Cơ sở dữ liệu** | **SQLite** (`sqlite-jdbc 3.47.1.0`) | Lưu trữ tài khoản (mật khẩu đã băm + salt), khóa công khai RSA và danh sách nhóm chat tại `data/server.db`. |
| **Video & Audio** | **Webcam Capture `0.3.12`** + **BridJ `0.7.0`**, **Java AWT `Robot`**, **Java Sound API** (`javax.sound.sampled`) | Thu hình từ Webcam vật lý, chia sẻ màn hình (Screen Share), camera ảo (Virtual Cam) và thu/phát âm thanh PCM 16kHz. |
| **Logging** | **SLF4J `2.0.16`** (`slf4j-api`, `slf4j-simple`) | Hỗ trợ logging cho các thư viện phụ thuộc (như Webcam Capture). |
| **Build & Quản lý gói** | **PowerShell Scripts (`build.ps1`)** & **Maven (`pom.xml`)** | Tự động tải 6 file `.jar` vào thư mục `lib/` và biên dịch trực tiếp bằng `javac` (không bắt buộc cài Maven). |

### Các thuật toán mật mã áp dụng (`CryptoUtils.java`)
1. **Trao đổi khóa & Định danh**: `RSA-2048` với padding `RSA/ECB/OAEPWithSHA-256AndMGF1Padding`.
2. **Mã hóa dữ liệu (AEAD)**: `AES-256-GCM` (`AES/GCM/NoPadding`), sinh **IV 96-bit (12 byte) ngẫu nhiên** cho từng tin nhắn, từng chunk file và từng gói media UDP; kèm **Authentication Tag 128-bit** giúp phát hiện ngay lập tức nếu dữ liệu bị sửa đổi trên đường truyền (`AEADBadTagException`).
3. **Lưu trữ mật khẩu**: `PBKDF2WithHmacSHA256` (65.536 vòng lặp, 16-byte random salt), so sánh chống tấn công thời gian bằng `MessageDigest.isEqual`.
4. **Toàn vẹn file & Fingerprint**: `SHA-256` dạng streaming (bộ đệm 64KB) để kiểm tra file lớn không tốn RAM và rút gọn 16 ký tự Hex đầu của Public Key làm RSA Fingerprint hiển thị trên UI.

---

## 2. Cấu Trúc Thư Mục Dự Án

```text
CHATAPP/
├── build.ps1                          # Script kiểm tra/tải thư viện lib/ và biên dịch JDK 21
├── run-server.ps1                     # Script khởi chạy Server (mặc định TCP 9000, UDP 9001)
├── run-client.ps1                     # Script khởi chạy Desktop Client
├── pom.xml                            # Khai báo cấu hình Maven & danh sách dependencies
├── docs/
│   └── PROTOCOL.md                    # Đặc tả chi tiết giao thức nhị phân TCP/UDP & bảng Opcode
├── lib/                               # Chứa 6 file .jar thư viện ngoài
└── src/
    ├── main/java/com/chatapp/
    │   ├── common/
    │   │   ├── crypto/
    │   │   │   └── CryptoUtils.java           # Toàn bộ hàm RSA, AES-GCM, PBKDF2, SHA-256
    │   │   ├── model/
    │   │   │   ├── UserInfo.java              # Model thông tin user (online, RSA fingerprint)
    │   │   │   ├── GroupInfo.java             # Model thông tin nhóm chat & danh sách thành viên
    │   │   │   └── FileTransferMeta.java      # Metadata phiên truyền file (size, chunks, sha256)
    │   │   └── protocol/
    │   │       ├── PacketType.java            # Enum 27 loại gói tin TCP (0x01 -> 0x53)
    │   │       ├── Packet.java                # Cấu trúc gói tin TCP (MAGIC, VERSION, TYPE, FLAGS, PAYLOAD)
    │   │       ├── PacketCodec.java           # Bộ mã hóa/giải mã nhị phân TCP & PayloadWriter/Reader
    │   │       └── UdpMediaPacket.java        # Cấu trúc gói tin media UDP (16-byte header, MTU safe)
    │   ├── server/
    │   │   ├── ChatServer.java                # Entry point Server: TCP ServerSocket + UDP Relay + SQLite
    │   │   ├── ClientHandler.java             # Xử lý từng kết nối TCP client (Zero-Knowledge Router)
    │   │   ├── DatabaseManager.java           # Quản lý SQLite (bảng users, groups, group_members)
    │   │   └── UdpMediaRelay.java             # Chuyển tiếp gói UDP mã hóa giữa các peer đang gọi
    │   └── client/
    │       ├── ChatClientApp.java             # Entry point Client (khởi tạo FlatDarkLaf & LoginDialog)
    │       ├── net/
    │       │   ├── NetworkClient.java         # Quản lý TCP Socket, luồng đọc gói tin, Heartbeat 25s
    │       │   ├── E2EEManager.java           # Quản lý cặp khóa RSA cá nhân, Session Key & Group Key
    │       │   ├── FileTransferManager.java   # Engine truyền file 64KB chunking + Sliding Window + Pause/Resume
    │       │   └── MediaCallManager.java      # Engine gọi Video/Audio UDP mã hóa (Webcam/Screen/Virtual)
    │       └── ui/
    │           ├── TelegramTheme.java         # Token màu Telegram Night Mode, avatar gradient, nút đa trạng thái, WallpaperPanel
    │           ├── TelegramIcons.java         # Bộ icon vector Graphics2D (máy bay giấy, camera, khóa, tick kép...) không lỗi font
    │           ├── LoginDialog.java           # Màn hình Đăng nhập / Đăng ký dạng thẻ nổi, chuyển tab Sign In / Register
    │           ├── MainFrame.java             # Cửa sổ 3 cột (Navigation Rail, Danh sách chat, Khung chat + Ngăn Chat Info)
    │           ├── FileTransferPanel.java     # Ngăn kéo tiến trình truyền file + nút Pause/Resume/Cancel & nút ẩn
    │           └── VideoCallDialog.java       # Cửa sổ Video Call (Ringing/Active, giữ tỷ lệ khung hình, PiP bo tròn) & IncomingCallDialog
    └── test/java/com/chatapp/
        └── IntegrationTest.java               # Bộ test tự động kiểm chứng toàn bộ luồng E2EE, File, Group, UDP
```

---

## 3. Cách Thức Code Hoạt Động

### Kiến trúc tổng thể (Zero-Knowledge Relay)

```mermaid
flowchart LR
    subgraph ClientA["Client A (Desktop Swing)"]
        A_UI["MainFrame / VideoCallDialog"]
        A_E2EE["E2EEManager (RSA + AES)"]
        A_NET["NetworkClient (TCP) & MediaCallManager (UDP)"]
    end

    subgraph Server["ChatServer (Zero-Knowledge)"]
        S_TCP["TCP ServerSocket :9000\n(ClientHandler ThreadPool)"]
        S_UDP["UdpMediaRelay :9001"]
        S_DB[("SQLite\ndata/server.db")]
    end

    subgraph ClientB["Client B (Desktop Swing)"]
        B_NET["NetworkClient (TCP) & MediaCallManager (UDP)"]
        B_E2EE["E2EEManager (RSA + AES)"]
        B_UI["MainFrame / VideoCallDialog"]
    end

    A_UI <--> A_E2EE <--> A_NET
    A_NET <-->|"TCP Binary Protocol\n(Ciphertext only)"| S_TCP
    A_NET <-->|"UDP Encrypted Media\n(Video/Audio)"| S_UDP
    S_TCP <--> S_DB
    S_TCP <-->|"TCP Binary Protocol\n(Ciphertext only)"| B_NET
    S_UDP <-->|"UDP Encrypted Media\n(Video/Audio)"| B_NET
    B_NET <--> B_E2EE <--> B_UI
```

### 3.1. Giao thức nhị phân TCP & Mô hình đa luồng
- **Đóng gói nhị phân (`PacketCodec`)**: Thay vì gửi JSON/Base64 gây phình dung lượng (~33%), hệ thống dùng khung nhị phân **10-byte Header cố định** (Big-Endian):
  - `MAGIC (2B = 0x4348 "CH")` → Phát hiện lệch luồng hoặc kết nối sai giao thức.
  - `VERSION (1B = 0x01)` → Kiểm soát phiên bản.
  - `TYPE (1B)` → Mã lệnh (`0x01`–`0x53`).
  - `FLAGS (2B)` → Cờ đánh dấu (`FLAG_ENCRYPTED = 0x0001`, ...).
  - `LENGTH (4B)` → Độ dài payload, giới hạn tối đa `16 MB` để chống tấn công tràn bộ nhớ (OOM DoS).
- **Đa luồng (Concurrency)**:
  - **Phía Server (`ChatServer` + `ClientHandler`)**: Vòng lặp `serverSocket.accept()` đẩy mỗi client mới vào `Executors.newCachedThreadPool()`. Danh sách user online lưu trong `ConcurrentHashMap<String, ClientHandler>`. Việc ghi ra `DataOutputStream` được đồng bộ qua `synchronized (sendLock)` để tránh trộn byte giữa các gói tin.
  - **Phía Client (`NetworkClient`)**: Chạy 1 luồng daemon `TCP-Reader` đọc gói tin liên tục và 1 `ScheduledExecutorService` (`TCP-Heartbeat`) gửi gói `HEARTBEAT` mỗi **25 giây** để giữ kết nối. Mọi cập nhật giao diện đều đưa về EDT thông qua `SwingUtilities.invokeLater(...)`.

### 3.2. Đăng ký, Đăng nhập & Định danh RSA
1. Tại `LoginDialog`, người dùng chọn chế độ **Sign In** hoặc **Register**, nhập Server Host/Port, Username, Password rồi bấm nút hành động chính.
2. `ClientHandler` gọi `DatabaseManager`:
   - Nếu đăng ký: băm mật khẩu bằng PBKDF2-SHA256 kèm salt ngẫu nhiên, lưu vào bảng `users`.
   - Nếu đăng nhập: kiểm tra hash mật khẩu và đảm bảo tài khoản chưa online ở phiên khác.
3. Thành công → Server trả về `AUTH_OK` (kèm `udpPort`).
4. Client khởi tạo `E2EEManager` (nạp hoặc tự sinh cặp khóa RSA-2048 tại `data/keys/<username>.pub` và `.priv`), mở `MainFrame` đồng bộ qua `SwingUtilities.invokeAndWait(...)` để gắn `PacketListener` trước, sau đó mới gửi `PUBKEY_REGISTER`. Server cập nhật khóa công khai, broadcast `USER_LIST` cho mọi client và gửi `GROUP_LIST` trực tiếp về `MainFrame`.

### 3.3. Luồng Chat 1-1 & Chat Nhóm E2EE
- **Chat 1-1**:
  1. Khi Alice nhắn tin cho Bob lần đầu (chưa có `peerSessionKey`): Client gửi `PUBKEY_REQ` xin RSA Public Key của Bob (chờ bất đồng bộ bằng `CompletableFuture<PublicKey>`).
  2. `E2EEManager` sinh ngẫu nhiên 1 khóa **AES-256 Session Key**, mã hóa khóa này bằng RSA Public Key của Bob (`RSA-OAEP`) rồi gửi qua `SESSION_KEY_EXCHANGE`.
  3. Bob dùng RSA Private Key của mình giải mã để lấy AES Session Key, lưu vào bộ nhớ và phản hồi `SESSION_KEY_ACK`.
  4. Mọi tin nhắn sau đó được mã hóa bằng `AES-256-GCM` với IV 12-byte ngẫu nhiên mới mỗi lần gửi (`CHAT_MSG`). Server chỉ chuyển tiếp `iv` và `ciphertext`, không thể đọc được nội dung.
  5. **Tự động đồng bộ lại khóa (Auto-healing)**: Khi đối phương chuyển trạng thái `offline ↔ online` (ví dụ khởi động lại client), khóa phiên cũ trong RAM sẽ tự động xóa (`removePeerSessionKey`) và trao đổi lại khóa mới để tránh lệch khóa giải mã.
- **Chat Nhóm**:
  1. Người tạo nhóm gửi `GROUP_CREATE` → Server lưu nhóm và danh sách thành viên vào SQLite (`groups`, `group_members`) rồi gửi `GROUP_LIST` cho từng thành viên.
  2. Khi gửi tin nhắn nhóm, client tạo (hoặc lấy) **AES-256 Group Room Key**, mã hóa khóa phòng này riêng cho từng thành viên bằng RSA Public Key của họ rồi phát tán qua `GROUP_KEY_DIST`.
  3. Tin nhắn nhóm (`GROUP_MSG`) chỉ cần mã hóa 1 lần bằng Group Room Key; Server phát tán bản mã tới các thành viên đang online.

### 3.4. Luồng Truyền File Dung Lượng Lớn (`FileTransferManager`)
- **Bộ nhớ cố định (< 2MB RAM)**: Không bao giờ nạp toàn bộ file vào RAM. Trước khi gửi, file được tính `SHA-256` theo luồng 64KB, sau đó gửi `FILE_OFFER` (chứa `transferId`, tên file, kích thước, tổng số chunk, mã SHA-256).
- **Truyền theo mảnh (Chunking) & Cửa sổ trượt (Sliding Window)**:
  - Khi bên nhận bấm chấp nhận (`FILE_ACCEPT`), bên gửi mở file bằng `RandomAccessFile`, đọc từng mảnh **64 KB**, mã hóa từng mảnh bằng **AES-256-GCM** rồi gửi `FILE_CHUNK`.
  - Đối với truyền file 1-1, hệ thống giới hạn tối đa **`MAX_IN_FLIGHT = 8` chunks (512 KB)** đang bay trên mạng chưa có `FILE_CHUNK_ACK`. Cơ chế flow-control này giúp không làm nghẽn băng thông TCP và giao diện chat vẫn mượt mà.
- **Pause / Resume / Cancel & Xác thực toàn vẹn**:
  - Hỗ trợ tạm dừng (`FILE_PAUSE`), tiếp tục từ đúng `chunkIndex` đang dở (`FILE_RESUME`), hoặc hủy bỏ (`FILE_CANCEL` sẽ đóng luồng và xóa file tạm `.part`).
  - Bên nhận ghi trực tiếp vào file tạm `<tên_file>.part`. Khi nhận `FILE_COMPLETE`, bên nhận tính lại `SHA-256` của file `.part`; nếu trùng khớp hoàn toàn với `FILE_OFFER` mới đổi tên thành file hoàn chỉnh, ngược lại sẽ xóa file lỗi và báo hỏng.

### 3.5. Luồng Gọi Video & Audio qua UDP Mã Hóa (`MediaCallManager`, `VideoCallDialog` & `UdpMediaRelay`)
1. **Báo hiệu qua TCP (Non-blocking)**:
   - Người gọi sinh `callId` ngẫu nhiên và 1 khóa tạm **AES-256 Call Key**, mã hóa bằng RSA Public Key của đối phương rồi gửi `CALL_INVITE`, đồng thời mở ngay `VideoCallDialog` ở trạng thái đang đổ chuông (có thể bấm **End Call** hủy cuộc gọi bất cứ lúc nào).
   - Người nhận hiển thị popup `IncomingCallDialog` bất đồng bộ (tự động đóng nếu người gọi cúp máy trước khi nghe). Khi bấm **Accept** (`CALL_ACCEPT`), cả 2 bên cùng khởi chạy `MediaCallManager`.
2. **Đăng ký Endpoint UDP & Keepalive**: Mỗi client mở `DatagramSocket` với bộ đệm **512 KB** (tránh rớt mảnh JPEG), gửi 3 gói `MEDIA_REGISTER` ngay khi bắt đầu và duy trì keepalive mỗi **3 giây** lên cổng UDP `9001` để `UdpMediaRelay` luôn giữ ánh xạ `IP:Port` của 2 bên.
3. **Luồng Video (`UDP-Video-Send`)**:
   - Hỗ trợ 3 nguồn linh hoạt: **Webcam vật lý** (tự động chọn độ phân giải gần nhất mà phần cứng hỗ trợ qua `pickBestViewSize`, fallback an toàn sang **Virtual Camera** nếu webcam bận/không có) và **Screen Share** (chụp màn hình bằng `java.awt.Robot`).
   - Ảnh được resize về `480x360` ở tốc độ `15 FPS`, nén JPEG (chất lượng `0.60`), cắt thành các mảnh nhỏ **≤ 1050 byte** (cộng 16B header + 12B IV + 16B GCM Tag = `1094 byte` < `1500 byte` Ethernet MTU để tránh phân mảnh IP).
   - Từng mảnh được mã hóa `AES-256-GCM` bằng Call Key và gửi qua UDP.
4. **Luồng Audio (`UDP-Audio-Send`)**: Thu âm từ micro qua `TargetDataLine` chuẩn **PCM 16kHz, 16-bit, mono** (mỗi khung 20ms = `640 byte`), mã hóa `AES-256-GCM` và gửi UDP.
5. **Luồng Nhận (`UDP-Media-Recv`)**: Giải mã `AES-256-GCM`; gói Audio đẩy thẳng ra loa (`SourceDataLine`); gói Video được ghép mảnh bởi `FrameAssembler` (dùng LRU cache tối đa **6 frame** để bỏ qua frame trễ) rồi hiển thị giữ nguyên tỷ lệ khung hình kèm khung PiP bo tròn.

### 3.6. Kiến Trúc Giao Diện 3 Cột Telegram Desktop (Night Mode)
- **Cột 1 — Navigation Rail (`72px`)**: Avatar cá nhân (bấm xem RSA-2048 Fingerprint), 3 thư mục lọc `All` / `Direct` / `Groups`, và nút tròn `+` tạo nhóm mới.
- **Cột 2 — Conversation List (`300px`)**: Tiêu đề mục + số người đang online, thanh tìm kiếm lọc real-time, danh sách hội thoại có hiệu ứng hover/selected, avatar gradient, chấm xanh online, xem trước tin cuối và huy hiệu tin chưa đọc.
- **Cột 3 — Chat Workspace & Ngăn Chat Info (`264px`)**: Nền hoa văn hình học chìm (`WallpaperPanel`), bong bóng tin nhắn bo tròn có viền hairline + dấu tick kép vector (`TelegramIcons.doubleCheck`), thanh soạn tin nổi ở đáy, và ngăn **Chat Info** bật/tắt bên phải hiển thị trạng thái mã hóa, Fingerprint và danh sách thành viên nhóm.

---

## 4. Hướng Dẫn Chạy Dự Án

### Yêu cầu môi trường
- **Java Development Kit (JDK) 21** trở lên (đảm bảo lệnh `java` và `javac` đã có trong biến môi trường `PATH`).
- **Windows PowerShell** (các script `.ps1` được viết sẵn cho Windows).
- Kết nối Internet (chỉ cần lần đầu nếu thư mục `lib/` chưa có sẵn 6 file `.jar`).

> Kiểm tra nhanh phiên bản Java trong PowerShell:
> ```powershell
> java -version
> javac -version
> ```

### Bước 1: Build dự án
Mở PowerShell tại thư mục gốc dự án (`CHATAPP`) và chạy:
```powershell
.\build.ps1
```
Script sẽ tự động:
1. Kiểm tra 6 file thư viện trong `lib/` (nếu thiếu sẽ tự tải từ Maven Central).
2. Biên dịch toàn bộ mã nguồn Java (`src/main/java`) bằng `javac -encoding UTF-8` vào thư mục `target\classes`.

*(Nếu bạn dùng IntelliJ IDEA / VS Code với Maven, bạn cũng có thể mở trực tiếp dự án bằng file `pom.xml`.)*

### Bước 2: Khởi chạy Server
Mở một cửa sổ PowerShell mới và chạy:
```powershell
.\run-server.ps1
```
Mặc định Server lắng nghe **TCP `9000`** và **UDP `9001`**, đồng thời tự tạo file cơ sở dữ liệu tại `data/server.db`.

Nếu muốn đổi cổng:
```powershell
.\run-server.ps1 -TcpPort 9500 -UdpPort 9501
```

### Bước 3: Khởi chạy Client (mở 2 cửa sổ để trải nghiệm)
Mở **2 cửa sổ PowerShell khác nhau** và chạy ở mỗi cửa sổ:
```powershell
.\run-client.ps1
```
- **Kết nối tới máy khác trong mạng LAN**: truyền IP máy chủ qua tham số `-HostAddress`:
  ```powershell
  .\run-client.ps1 -HostAddress 192.168.1.10 -TcpPort 9000 -UdpPort 9001
  ```
- **Lưu ý kỹ thuật**: Script `run-client.ps1` đã tự động gắn cờ `--add-opens java.base/java.lang=ALL-UNNAMED` để thư viện `bridj` / `webcam-capture` hoạt động ổn định trên JDK 21.
- **Thử nghiệm nhanh**:
  1. Ở Client 1: nhập `alice` / mật khẩu (≥ 3 ký tự) → bấm **Register**.
  2. Ở Client 2: nhập `bob` / mật khẩu (≥ 3 ký tự) → bấm **Register**.
  3. Chọn đối phương ở cột bên trái để nhắn tin E2EE, tạo nhóm (`+ Create Group`), gửi file (`📎 File`), hoặc gọi video (`📹 Video Call`).

### Bước 4: Chạy bộ kiểm thử tự động (`IntegrationTest`)
Dự án có sẵn bộ test tích hợp (`src/test/java/com/chatapp/IntegrationTest.java`) kiểm tra tự động 5 hạng mục:
1. Mã hóa RSA-2048 OAEP, AES-256-GCM, phát hiện giả mạo bản mã (`AEADBadTagException`), và PBKDF2.
2. Luồng đăng ký, đăng nhập, trao đổi khóa và chat 1-1 E2EE.
3. Truyền file lớn **2.5 MB** (40 chunk x 64KB) và kiểm tra mã băm SHA-256.
4. Phân phối khóa phòng nhóm (`GROUP_KEY_DIST`) và nhắn tin nhóm mã hóa.
5. Chuyển tiếp gói tin Media UDP có mã hóa qua `UdpMediaRelay`.

Chạy kiểm thử bằng PowerShell tại thư mục gốc dự án:
```powershell
.\build.ps1
$cp = "target\classes;" + ((Get-ChildItem lib\*.jar | ForEach-Object { $_.FullName }) -join ";")
javac -encoding UTF-8 -d target\classes -cp $cp src\test\java\com\chatapp\IntegrationTest.java
java -Dfile.encoding=UTF-8 -cp $cp com.chatapp.IntegrationTest
```
Kết quả thành công sẽ hiển thị: `=== ALL TESTS PASSED SUCCESSFULLY ===`.

---

## 5. Dữ Liệu Sinh Ra & Lưu Ý Mạng LAN

- **File dữ liệu runtime**:
  - `data/server.db`: Cơ sở dữ liệu SQLite của Server (chứa user, password hash, RSA public key, danh sách nhóm).
  - `data/keys/<username>.pub` & `data/keys/<username>.priv`: Cặp khóa RSA-2048 của từng client (không bao giờ gửi `.priv` lên Server).
- **Chạy qua mạng LAN (2 máy khác nhau)**:
  - Trên máy chạy Server, cần mở Windows Defender Firewall (Inbound Rules) cho cổng **TCP `9000`** và **UDP `9001`**.
  - Nếu máy không có Webcam vật lý hoặc đang mở 2 Client trên cùng 1 máy (1 Webcam chỉ mở được bởi 1 tiến trình), Client thứ 2 sẽ tự động chuyển sang **Virtual Camera** hoặc bạn có thể chuyển sang **Screen Share** ngay trong cửa sổ cuộc gọi.
