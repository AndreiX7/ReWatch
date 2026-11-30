package com.wendify.rewatch.format;

/**
 * One recorded client-bound packet: when it arrived (milliseconds since the recording started), which protocol phase
 * it belongs to, and its wire form (packet id followed by the body, exactly as the protocol codec writes it).
 */
public record PacketRecord(int timeMs, byte phase, byte[] data) {
    public static final byte PHASE_CONFIGURATION = 0;
    public static final byte PHASE_PLAY = 1;
}
