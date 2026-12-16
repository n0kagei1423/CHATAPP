package com.chatapp.common.protocol;

import java.nio.ByteBuffer;

/**
 * Custom UDP Binary Media Packet (16-byte header + encrypted media payload):
 * +----------+-------+---------+----------+----------+----------+--------+-------------+
 * | MAGIC 2B | MEDIA | CALL_ID | FRAME_ID | FRAG_IDX | FRAG_TOT | IV_LEN | IV + CIPHER |
 * | 0x5643   | 1B    | 4B      | 4B       | 2B       | 2B       | 1B     | <= 1150B    |
 * +----------+-------+---------+----------+----------+----------+--------+-------------+
 */
public final class UdpMediaPacket {

    public static final short MAGIC = 0x5643; // "VC"
    public static final int HEADER_SIZE = 16;
    public static final int MAX_FRAG_PLAINTEXT = 1050; // Safe under 1500B MTU after IV(12) + GCM Tag(16) + Header(16)

    public static final byte MEDIA_VIDEO = 0x01;
    public static final byte MEDIA_AUDIO = 0x02;
    public static final byte MEDIA_REGISTER = 0x03;

    private final byte mediaType;
    private final int callId;
    private final int frameId;
    private final int fragIndex;
    private final int fragTotal;
    private final byte[] iv;
    private final byte[] data;

    public UdpMediaPacket(byte mediaType, int callId, int frameId, int fragIndex, int fragTotal, byte[] iv, byte[] data) {
        this.mediaType = mediaType;
        this.callId = callId;
        this.frameId = frameId;
        this.fragIndex = fragIndex;
        this.fragTotal = fragTotal;
        this.iv = iv != null ? iv : new byte[0];
        this.data = data != null ? data : new byte[0];
    }

    public byte getMediaType() { return mediaType; }
    public int getCallId() { return callId; }
    public int getFrameId() { return frameId; }
    public int getFragIndex() { return fragIndex; }
    public int getFragTotal() { return fragTotal; }
    public byte[] getIv() { return iv; }
    public byte[] getData() { return data; }

    public byte[] encode() {
        ByteBuffer buf = ByteBuffer.allocate(HEADER_SIZE + iv.length + data.length);
        buf.putShort(MAGIC);
        buf.put(mediaType);
        buf.putInt(callId);
        buf.putInt(frameId);
        buf.putShort((short) fragIndex);
        buf.putShort((short) fragTotal);
        buf.put((byte) iv.length);
        buf.put(iv);
        buf.put(data);
        return buf.array();
    }

    public static UdpMediaPacket decode(byte[] raw, int length) {
        if (length < HEADER_SIZE) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(raw, 0, length);
        short magic = buf.getShort();
        if (magic != MAGIC) {
            return null;
        }
        byte mediaType = buf.get();
        int callId = buf.getInt();
        int frameId = buf.getInt();
        int fragIndex = buf.getShort() & 0xFFFF;
        int fragTotal = buf.getShort() & 0xFFFF;
        int ivLen = buf.get() & 0xFF;
        if (HEADER_SIZE + ivLen > length) {
            return null;
        }
        byte[] iv = new byte[ivLen];
        if (ivLen > 0) {
            buf.get(iv);
        }
        int dataLen = length - HEADER_SIZE - ivLen;
        byte[] data = new byte[dataLen];
        if (dataLen > 0) {
            buf.get(data);
        }
        return new UdpMediaPacket(mediaType, callId, frameId, fragIndex, fragTotal, iv, data);
    }
}
