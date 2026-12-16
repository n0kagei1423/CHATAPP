package com.chatapp.common.protocol;

/**
 * Custom TCP Binary Packet:
 * +----------+---------+------+-------+--------+---------+
 * | MAGIC 2B | VER 1B  | TYPE | FLAGS | LENGTH | PAYLOAD |
 * | 0x4348   | 0x01    | 1B   | 2B    | 4B     | N bytes |
 * +----------+---------+------+-------+--------+---------+
 */
public final class Packet {

    public static final short MAGIC = 0x4348; // "CH"
    public static final byte VERSION = 0x01;
    public static final int HEADER_SIZE = 10;
    public static final int MAX_PAYLOAD_SIZE = 16 * 1024 * 1024; // 16 MB safety guard

    public static final short FLAG_NONE = 0x0000;
    public static final short FLAG_ENCRYPTED = 0x0001;
    public static final short FLAG_COMPRESSED = 0x0002;
    public static final short FLAG_ACK_REQUIRED = 0x0004;

    private final PacketType type;
    private final short flags;
    private final byte[] payload;

    public Packet(PacketType type, byte[] payload) {
        this(type, FLAG_NONE, payload);
    }

    public Packet(PacketType type, short flags, byte[] payload) {
        this.type = type;
        this.flags = flags;
        this.payload = payload != null ? payload : new byte[0];
    }

    public PacketType getType() {
        return type;
    }

    public short getFlags() {
        return flags;
    }

    public boolean isEncrypted() {
        return (flags & FLAG_ENCRYPTED) != 0;
    }

    public byte[] getPayload() {
        return payload;
    }

    @Override
    public String toString() {
        return "Packet{type=" + type + ", flags=0x" + Integer.toHexString(flags & 0xFFFF)
                + ", length=" + payload.length + "}";
    }
}
