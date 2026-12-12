package com.blogspot.developersu.ns_usbloader.service;

import static android.widget.Toast.LENGTH_LONG;
import static com.blogspot.developersu.ns_usbloader.NsConstants.NS_RESULT_PROGRESS_INDETERMINATE;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.blogspot.developersu.ns_usbloader.R;
import com.blogspot.developersu.ns_usbloader.service.utility.Consumer;
import com.blogspot.developersu.ns_usbloader.service.utility.ServiceResultingDataSet;
import com.blogspot.developersu.ns_usbloader.view.NSPElement;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * Sends a Fusée Gelée payload to a NS in RCM mode (USB VID 0x0955 / PID 0x7321).
 * Port of the desktop NS-USBloader's `nsusbloader.Utilities.Rcm`:
 * 1) read 16-byte device ID (bulk IN 0x81);
 * 2) build the buffer and send it in 4096-byte chunks (bulk OUT 0x01);
 * 3) "smash the stack" with a 0x7000-byte control-IN GET_STATUS (see RcmSmash).
 * <p>
 * NOTE: exactly one payload file per injection - only the first payload ever runs,
 * the NS re-enters RCM (or boots) after that.
 */
public class RcmPayload extends UsbTransfer {

    static final byte[] INIT_SEQ = {(byte) 0x98, (byte) 0x02, (byte) 0x03};

    static final byte[] MEZZO = {
            (byte) 0x5c, (byte) 0x00, (byte) 0x9f, (byte) 0xe5, (byte) 0x5c, (byte) 0x10, (byte) 0x9f, (byte) 0xe5, (byte) 0x5c, (byte) 0x20, (byte) 0x9f, (byte) 0xe5, (byte) 0x01, (byte) 0x20, (byte) 0x42, (byte) 0xe0,
            (byte) 0x0e, (byte) 0x00, (byte) 0x00, (byte) 0xeb, (byte) 0x48, (byte) 0x00, (byte) 0x9f, (byte) 0xe5, (byte) 0x10, (byte) 0xff, (byte) 0x2f, (byte) 0xe1, (byte) 0x00, (byte) 0x00, (byte) 0xa0, (byte) 0xe1,
            (byte) 0x48, (byte) 0x00, (byte) 0x9f, (byte) 0xe5, (byte) 0x48, (byte) 0x10, (byte) 0x9f, (byte) 0xe5, (byte) 0x01, (byte) 0x29, (byte) 0xa0, (byte) 0xe3, (byte) 0x07, (byte) 0x00, (byte) 0x00, (byte) 0xeb,
            (byte) 0x38, (byte) 0x00, (byte) 0x9f, (byte) 0xe5, (byte) 0x01, (byte) 0x19, (byte) 0xa0, (byte) 0xe3, (byte) 0x01, (byte) 0x00, (byte) 0x80, (byte) 0xe0, (byte) 0x34, (byte) 0x10, (byte) 0x9f, (byte) 0xe5,
            (byte) 0x03, (byte) 0x28, (byte) 0xa0, (byte) 0xe3, (byte) 0x01, (byte) 0x00, (byte) 0x00, (byte) 0xeb, (byte) 0x20, (byte) 0x00, (byte) 0x9f, (byte) 0xe5, (byte) 0x10, (byte) 0xff, (byte) 0x2f, (byte) 0xe1,
            (byte) 0x04, (byte) 0x30, (byte) 0x91, (byte) 0xe4, (byte) 0x04, (byte) 0x30, (byte) 0x80, (byte) 0xe4, (byte) 0x04, (byte) 0x20, (byte) 0x52, (byte) 0xe2, (byte) 0xfb, (byte) 0xff, (byte) 0xff, (byte) 0x1a,
            (byte) 0x1e, (byte) 0xff, (byte) 0x2f, (byte) 0xe1, (byte) 0x00, (byte) 0xf0, (byte) 0x00, (byte) 0x40, (byte) 0x20, (byte) 0x00, (byte) 0x01, (byte) 0x40, (byte) 0x7c, (byte) 0x00, (byte) 0x01, (byte) 0x40,
            (byte) 0x00, (byte) 0x00, (byte) 0x01, (byte) 0x40, (byte) 0x40, (byte) 0x0e, (byte) 0x01, (byte) 0x40, (byte) 0x00, (byte) 0x70, (byte) 0x01, (byte) 0x40
    }; // 124 bytes

    static final byte[] SPRAY_PATTERN = {0x00, 0x00, 0x01, 0x40};

    // 16 KiB minimum; 126296 b is the biggest size per CTCaer
    public static final int MIN_PAYLOAD_FILE_SIZE = 16384;
    public static final int MAX_PAYLOAD_FILE_SIZE = 126296;
    static final int MAX_TOTAL_SIZE = 0x30298;
    static final int CHUNK_SIZE = 4096;

    static final int MEZZO_OFFSET = 680;
    static final int PAYLOAD_HEAD_OFFSET = 4328;
    static final int SPRAY_OFFSET = 20712;
    static final int SPRAY_WORDS = 2160;
    static final int PAYLOAD_TAIL_OFFSET = 29352;
    // ---------------------------------------------------------------------------------

    public RcmPayload(Context context,
                      ArrayList<NSPElement> nspElements,
                      Consumer<Integer> progressCallback,
                      Consumer<ServiceResultingDataSet> serviceCallback,
                      UsbDevice usbDevice,
                      UsbManager usbManager) throws Exception {
        // forceClaim: some phone stacks auto-bind a driver to the RCM device
        super(context, nspElements, progressCallback, serviceCallback, usbDevice, usbManager, true);
    }

    /**
     * Builds the fusee-launcher buffer out of the raw payload file
     */
    static byte[] preparePayload(byte[] pldFile) throws Exception {
        int pldFileSize = pldFile.length;
        if (pldFileSize < MIN_PAYLOAD_FILE_SIZE || pldFileSize > MAX_PAYLOAD_FILE_SIZE) {
            throw new Exception("File size of this payload looks weird ("
                    + pldFileSize + ", allowed " + MIN_PAYLOAD_FILE_SIZE + ".." + MAX_PAYLOAD_FILE_SIZE + ")");
        }

        int totalSize = PAYLOAD_HEAD_OFFSET + pldFileSize + SPRAY_WORDS * 4;
        totalSize += CHUNK_SIZE - (totalSize % CHUNK_SIZE);
        // Flip buffer story to get 0x40009000 (hi) buf to always smash with 0x7000 (dec: 28672)
        if ((totalSize / CHUNK_SIZE % 2) == 0)
            totalSize += CHUNK_SIZE;
        if (totalSize > MAX_TOTAL_SIZE) {
            throw new Exception("File size of the payload is too big. Comparing to maximum size, "
                    + "it's greater to " + (totalSize - MAX_TOTAL_SIZE) + " bytes!");
        }

        byte[] fullPayload = new byte[totalSize];
        System.arraycopy(INIT_SEQ, 0, fullPayload, 0, INIT_SEQ.length);
        System.arraycopy(MEZZO, 0, fullPayload, MEZZO_OFFSET, MEZZO.length);
        System.arraycopy(pldFile, 0, fullPayload, PAYLOAD_HEAD_OFFSET, MIN_PAYLOAD_FILE_SIZE);
        for (int i = 0; i < SPRAY_WORDS; i++) {
            System.arraycopy(SPRAY_PATTERN, 0, fullPayload, SPRAY_OFFSET + i * 4, 4);
        }
        System.arraycopy(pldFile, MIN_PAYLOAD_FILE_SIZE, fullPayload, PAYLOAD_TAIL_OFFSET,
                pldFileSize - MIN_PAYLOAD_FILE_SIZE);
        return fullPayload;
    }

    @Override
    protected void doTransfer() throws Exception {
        if (nspElements.size() != 1) {
            throw new Exception("Exactly one payload file is expected, got " + nspElements.size());
        }
        if (!RcmSmash.isAvailable()) {
            throw new Exception(context.getString(R.string.rcm_err_not_supported));
        }

        NSPElement payloadElement = nspElements.get(0);
        updateProgressBar(NS_RESULT_PROGRESS_INDETERMINATE); // reading file + prep, unknown share

        byte[] pldFile = readPayloadFile(payloadElement);
        byte[] fullPayload = preparePayload(pldFile);

        // Step 1: read and show device ID (16 bytes, bulk IN).
        byte[] deviceId = readUsbOnce(context.getString(R.string.rcm_err_device_id));
        StringBuilder hex = new StringBuilder();
        for (byte b : deviceId)
            hex.append(String.format("%02x", b));
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(context, "RCM NS ID: " + hex, LENGTH_LONG).show());

        // Step 2: send the exploit buffer in 4096-byte chunks.
        int total = fullPayload.length;
        for (int offset = 0; offset < total; offset += CHUNK_SIZE) {
            if (Thread.currentThread().isInterrupted()) {
                throw new Exception(context.getString(R.string.rcm_err_interrupted));
            }
            int chunkEnd = Math.min(offset + CHUNK_SIZE, total);
            writeUsb(Arrays.copyOfRange(fullPayload, offset, chunkEnd),
                    context.getString(R.string.rcm_err_chunk_failed, offset / CHUNK_SIZE));
            updateProgressBar(offset + CHUNK_SIZE, total);
        }

        // Step 3: smash the stack (triggers payload execution on the NS).
        int smashResult = RcmSmash.smashNative(getConnection().getFileDescriptor());
        if (smashResult != 0) {
            throw new Exception(context.getString(R.string.rcm_err_smash_failed, smashResult));
        }

        payloadElement.setStatus(context.getString(R.string.rcm_status_sent));
    }

    private byte[] readPayloadFile(NSPElement payloadElement) throws Exception {
        try (InputStream in = context.getContentResolver().openInputStream(payloadElement.getUri())) {
            if (in == null) {
                throw new Exception("Unable to open payload file " + payloadElement.getFilename());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new Exception("Failed to retrieve data from payload file: " + e.getMessage());
        }
    }
}
