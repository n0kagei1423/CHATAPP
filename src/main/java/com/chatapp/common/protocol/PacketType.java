package com.chatapp.common.protocol;

/**
 * Packet Type identifiers for the custom TCP binary protocol.
 */
public enum PacketType {
    // 0x01 - 0x0F: Auth & Presence
    REGISTER((byte) 0x01),
    LOGIN((byte) 0x02),
    AUTH_OK((byte) 0x03),
    AUTH_FAIL((byte) 0x04),
    USER_LIST((byte) 0x05),
    HEARTBEAT((byte) 0x06),
    LOGOUT((byte) 0x07),

    // 0x10 - 0x1F: E2EE Key Exchange
    PUBKEY_REGISTER((byte) 0x10),
    PUBKEY_REQ((byte) 0x11),
    PUBKEY_RES((byte) 0x12),
    SESSION_KEY_EXCHANGE((byte) 0x13),
    SESSION_KEY_ACK((byte) 0x14),

    // 0x20 - 0x2F: 1-1 Encrypted Chat
    CHAT_MSG((byte) 0x20),
    CHAT_ACK((byte) 0x21),

    // 0x30 - 0x3F: Group Chat (Room Key E2EE)
    GROUP_CREATE((byte) 0x30),
    GROUP_LIST((byte) 0x31),
    GROUP_KEY_DIST((byte) 0x32),
    GROUP_MSG((byte) 0x33),

    // 0x40 - 0x4F: Chunked Large File Transfer
    FILE_OFFER((byte) 0x40),
    FILE_ACCEPT((byte) 0x41),
    FILE_REJECT((byte) 0x42),
    FILE_CHUNK((byte) 0x43),
    FILE_CHUNK_ACK((byte) 0x44),
    FILE_PAUSE((byte) 0x45),
    FILE_RESUME((byte) 0x46),
    FILE_CANCEL((byte) 0x47),
    FILE_COMPLETE((byte) 0x48),

    // 0x50 - 0x5F: Video/Audio Call Signaling
    CALL_INVITE((byte) 0x50),
    CALL_ACCEPT((byte) 0x51),
    CALL_REJECT((byte) 0x52),
    CALL_END((byte) 0x53),
    UDP_REGISTER((byte) 0x54);

    private final byte code;

    PacketType(byte code) {
        this.code = code;
    }

    public byte getCode() {
        return code;
    }

    public static PacketType fromCode(byte code) {
        for (PacketType pt : values()) {
            if (pt.code == code) {
                return pt;
            }
        }
        throw new IllegalArgumentException(String.format("Unknown PacketType code: 0x%02X", code));
    }
}
