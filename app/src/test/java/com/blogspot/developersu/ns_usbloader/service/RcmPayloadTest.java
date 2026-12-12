package com.blogspot.developersu.ns_usbloader.service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.Arrays;

/**
 * Buffer layout tests for RcmPayload.preparePayload() (no USB device needed).
 */
public class RcmPayloadTest {

    private static byte[] patternPayload(int size) {
        byte[] payload = new byte[size];
        for (int i = 0; i < size; i++) {
            payload[i] = (byte) (i % 251);
        }
        return payload;
    }

    @Test
    public void rejectsTooSmallPayload() {
        try {
            RcmPayload.preparePayload(patternPayload(RcmPayload.MIN_PAYLOAD_FILE_SIZE - 1));
            fail("Payload below minimum size must be rejected");
        } catch (Exception expected) { /* ok */ }
    }

    @Test
    public void rejectsTooBigPayload() {
        try {
            RcmPayload.preparePayload(patternPayload(RcmPayload.MAX_PAYLOAD_FILE_SIZE + 1));
            fail("Payload above maximum size must be rejected");
        } catch (Exception expected) { /* ok */ }
    }

    @Test
    public void totalSizeIsChunkAlignedAndOdd() throws Exception {
        for (int size : new int[]{16384, 16385, 50_000, 100_000, 126296}) {
            byte[] buffer = RcmPayload.preparePayload(patternPayload(size));
            assertEquals("buffer must be chunk-aligned", 0, buffer.length % RcmPayload.CHUNK_SIZE);
            assertEquals("odd number of chunks (last one must land on the hi DMA buffer)",
                    1, (buffer.length / RcmPayload.CHUNK_SIZE) % 2);
            assertTrue("buffer must fit the whole payload", buffer.length >= 4328 + size + 8640);
            assertTrue("buffer must not exceed the exploit limit", buffer.length <= 0x30298);
        }
    }

    @Test
    public void knownBufferSizes() throws Exception {
        // 4328 + 16384 + 8640 = 29352 -> rounded up 32768 (8 chunks) -> odd-forcing -> 36864
        assertEquals(36864, RcmPayload.preparePayload(patternPayload(16384)).length);
        // 4328 + 126296 + 8640 = 139264 (34 chunks) -> odd-forcing -> 143360
        assertEquals(143360, RcmPayload.preparePayload(patternPayload(126296)).length);
    }

    @Test
    public void bufferLayout() throws Exception {
        int size = 20_000; // forces a non-empty payload "tail" section
        byte[] pld = patternPayload(size);
        byte[] buffer = RcmPayload.preparePayload(pld);

        assertArrayEquals(RcmPayload.INIT_SEQ, Arrays.copyOfRange(buffer, 0, RcmPayload.INIT_SEQ.length));
        assertArrayEquals(RcmPayload.MEZZO,
                Arrays.copyOfRange(buffer, RcmPayload.MEZZO_OFFSET, RcmPayload.MEZZO_OFFSET + RcmPayload.MEZZO.length));
        assertArrayEquals(Arrays.copyOfRange(pld, 0, RcmPayload.MIN_PAYLOAD_FILE_SIZE),
                Arrays.copyOfRange(buffer, RcmPayload.PAYLOAD_HEAD_OFFSET,
                        RcmPayload.PAYLOAD_HEAD_OFFSET + RcmPayload.MIN_PAYLOAD_FILE_SIZE));
        assertArrayEquals(Arrays.copyOfRange(pld, RcmPayload.MIN_PAYLOAD_FILE_SIZE, size),
                Arrays.copyOfRange(buffer, RcmPayload.PAYLOAD_TAIL_OFFSET,
                        RcmPayload.PAYLOAD_TAIL_OFFSET + (size - RcmPayload.MIN_PAYLOAD_FILE_SIZE)));

        for (int i = 0; i < RcmPayload.SPRAY_WORDS; i++) {
            assertArrayEquals(RcmPayload.SPRAY_PATTERN,
                    Arrays.copyOfRange(buffer, RcmPayload.SPRAY_OFFSET + i * 4, RcmPayload.SPRAY_OFFSET + i * 4 + 4));
        }

        // Zero-filled areas: header gap and everything after the copied payload tail
        for (int i = RcmPayload.INIT_SEQ.length; i < RcmPayload.MEZZO_OFFSET; i++) {
            assertEquals("gap after initSeq must be zero-filled", 0, buffer[i]);
        }
        for (int i = RcmPayload.PAYLOAD_TAIL_OFFSET + (size - RcmPayload.MIN_PAYLOAD_FILE_SIZE);
             i < buffer.length; i++) {
            assertEquals("padding after payload must be zero-filled", 0, buffer[i]);
        }
    }
}
