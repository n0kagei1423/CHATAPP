package com.chatapp.common.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Binary encoder/decoder for the 10-byte header + payload TCP protocol.
 */
public final class PacketCodec {

    private PacketCodec() {}

    public static void writePacket(DataOutputStream out, Packet packet) throws IOException {
        byte[] payload = packet.getPayload();
        if (payload.length > Packet.MAX_PAYLOAD_SIZE) {
            throw new IOException("Payload exceeds max limit: " + payload.length);
        }
        out.writeShort(Packet.MAGIC);
        out.writeByte(Packet.VERSION);
        out.writeByte(packet.getType().getCode());
        out.writeShort(packet.getFlags());
        out.writeInt(payload.length);
        if (payload.length > 0) {
            out.write(payload);
        }
        out.flush();
    }

    public static Packet readPacket(DataInputStream in) throws IOException {
        short magic = in.readShort();
        if (magic != Packet.MAGIC) {
            throw new IOException(String.format("Invalid packet MAGIC: 0x%04X", magic & 0xFFFF));
        }
        byte version = in.readByte();
        if (version != Packet.VERSION) {
            throw new IOException("Unsupported protocol version: " + version);
        }
        byte typeCode = in.readByte();
        PacketType type = PacketType.fromCode(typeCode);
        short flags = in.readShort();
        int length = in.readInt();
        if (length < 0 || length > Packet.MAX_PAYLOAD_SIZE) {
            throw new IOException("Invalid payload length: " + length);
        }
        byte[] payload = new byte[length];
        if (length > 0) {
            in.readFully(payload);
        }
        return new Packet(type, flags, payload);
    }

    /**
     * Helper to build structured binary payloads without Base64 bloat.
     */
    public static final class PayloadWriter {
        private final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        private final DataOutputStream dos = new DataOutputStream(baos);

        public PayloadWriter writeString(String value) throws IOException {
            byte[] bytes = (value != null ? value : "").getBytes(StandardCharsets.UTF_8);
            dos.writeInt(bytes.length);
            dos.write(bytes);
            return this;
        }

        public PayloadWriter writeBytes(byte[] bytes) throws IOException {
            if (bytes == null) {
                dos.writeInt(0);
            } else {
                dos.writeInt(bytes.length);
                dos.write(bytes);
            }
            return this;
        }

        public PayloadWriter writeInt(int value) throws IOException {
            dos.writeInt(value);
            return this;
        }

        public PayloadWriter writeLong(long value) throws IOException {
            dos.writeLong(value);
            return this;
        }

        public PayloadWriter writeBoolean(boolean value) throws IOException {
            dos.writeBoolean(value);
            return this;
        }

        public byte[] toByteArray() throws IOException {
            dos.flush();
            return baos.toByteArray();
        }
    }

    /**
     * Helper to parse structured binary payloads.
     */
    public static final class PayloadReader {
        private final DataInputStream dis;

        public PayloadReader(byte[] payload) {
            this.dis = new DataInputStream(new ByteArrayInputStream(payload));
        }

        public String readString() throws IOException {
            int len = dis.readInt();
            if (len < 0 || len > Packet.MAX_PAYLOAD_SIZE) {
                throw new IOException("Invalid string length: " + len);
            }
            byte[] bytes = new byte[len];
            dis.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }

        public byte[] readBytes() throws IOException {
            int len = dis.readInt();
            if (len < 0 || len > Packet.MAX_PAYLOAD_SIZE) {
                throw new IOException("Invalid byte array length: " + len);
            }
            byte[] bytes = new byte[len];
            if (len > 0) {
                dis.readFully(bytes);
            }
            return bytes;
        }

        public int readInt() throws IOException {
            return dis.readInt();
        }

        public long readLong() throws IOException {
            return dis.readLong();
        }

        public boolean readBoolean() throws IOException {
            return dis.readBoolean();
        }
    }
}
