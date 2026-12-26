package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ServerClockTest {
    private static ServerClock clock(int count, java.util.function.IntToDoubleFunction late) {
        double[] times = new double[count];
        double[] ticks = new double[count];
        for (int i = 0; i < count; i++) {
            times[i] = 500 + 1000 * i + late.applyAsDouble(i);
            ticks[i] = 8000 + 20 * i;
        }
        return new ServerClock(times, ticks);
    }

    @Test
    void anEvenServerIsFollowedExactly() {
        ServerClock clock = clock(30, i -> 0);
        for (double t = 0; t < 30000; t += 130) {
            assertEquals(8000 + (t - 500) / 50, clock.at(t), 1e-6);
            assertEquals(8000 + (t - 500) / 50, clock.arriving(t), 1e-6);
        }
    }

    @Test
    void lateMessagesHardlyChangeTheSpeed() {
        ServerClock clock = clock(30, i -> i == 14 ? 400 : i * 37 % 60);
        for (double t = 4000; t < 26000; t += 50) {
            assertEquals(1, clock.at(t + 50) - clock.at(t), 0.08);
        }
    }

    @Test
    void aSlowServerIsFollowedAtItsSpeed() {
        ServerClock clock = clock(30, i -> 500 * i);
        assertEquals(20.0 / 30, clock.at(20050) - clock.at(20000), 1e-6);
    }

    @Test
    void anEvenBusyOrSlowServerIsSteady() {
        for (ServerClock clock : new ServerClock[] {clock(30, i -> 0), clock(30, i -> i * 37 % 60), clock(30, i -> i == 14 ? 200 : 0),
                clock(30, i -> 500 * i)}) {
            for (double t = 0; t < 30000; t += 130) {
                assertTrue(clock.isSteady(t));
            }
        }
    }

    @Test
    void aroundALagTheClockIsNotSteady() {
        // The server hangs for 2.5 s after the 15th message and never makes up for it.
        ServerClock clock = clock(40, i -> i > 14 ? 2500 : 0);
        assertTrue(clock.isSteady(5000));
        for (double t = 10000; t < 22000; t += 130) {
            assertFalse(clock.isSteady(t));
        }
        assertTrue(clock.isSteady(28000));
        // It hangs for 600 ms and makes up for it, so only one message is late.
        clock = clock(40, i -> i == 14 ? 600 : 0);
        assertTrue(clock.isSteady(5000));
        assertFalse(clock.isSteady(14000));
        assertTrue(clock.isSteady(22000));
    }

    @Test
    void withHardlyAnyTimesItStillRuns() {
        assertEquals(8010, clock(1, i -> 0).at(1000), 1e-6);
    }

    @Test
    void theTimeIsReadFromItsMessageOnly() {
        byte[] plain = java.nio.ByteBuffer.allocate(17).put((byte) 100).putLong(81234).putLong(6000).array();
        ServerClock.Message message = new ServerClock.Message(new byte[] {100}, false);
        assertEquals(81234, message.time(plain));
        assertEquals(-1, message.time(new byte[17]));
        assertEquals(-1, message.time(new byte[] {100}));
    }

    @Test
    void aNeoForgeServersTimeIsReadToo() {
        for (long time : new long[] {5, 300, 81234, 9_000_000_000L}) {
            var payload = new net.neoforged.neoforge.network.payload.ClientboundCustomSetTimePayload(time, 6000, true, 0, 1);
            io.netty.buffer.ByteBuf buf = io.netty.buffer.Unpooled.buffer().writeByte(25).writeByte(7);
            net.minecraft.network.VarLong.write(buf, time);
            net.minecraft.network.VarLong.write(buf, 6000);
            byte[] data = io.netty.buffer.ByteBufUtil.getBytes(buf.writeBoolean(true).writeFloat(0).writeFloat(1));
            ServerClock.Message message = ServerClock.Message.of(new net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket(payload), data);
            assertEquals(2, message.start().length);
            assertEquals(time, message.time(data));
        }
    }

    @Test
    void neoForgesOwnMessageReplacesThePlainOneFromJoining() {
        ServerClock.Message plain = new ServerClock.Message(new byte[] {100}, false);
        ServerClock.Message own = new ServerClock.Message(new byte[] {25}, true);
        assertTrue(plain.isBetterThan(null));
        assertTrue(own.isBetterThan(plain));
        assertFalse(plain.isBetterThan(own));
        assertFalse(own.isBetterThan(own));
    }
}
