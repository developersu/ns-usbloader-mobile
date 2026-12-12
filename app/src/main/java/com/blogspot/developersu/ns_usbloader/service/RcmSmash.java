package com.blogspot.developersu.ns_usbloader.service;

/**
 * Java side of the native RCM "stack smash" (app/src/main/cpp/rcm_smash.c).
 * Trigger is a control-IN request of 0x7000 bytes which Android's
 * UsbDeviceConnection.controlTransfer() can't reliably issue, so it's done with
 * ioctl(USBDEVFS_SUBMITURB) on the connection's fd. Same to desktop NS-USBloader does on Linux.
 */
public final class RcmSmash {

    private static final boolean LIB_LOADED;

    static {
        boolean loaded;
        try {
            System.loadLibrary("rcm-smash");
            loaded = true;
        } catch (UnsatisfiedLinkError e) {
            // Old devices (API < 21) or unsupported ABI. RCM support gets disabled.
            loaded = false;
        }
        LIB_LOADED = loaded;
    }

    private RcmSmash() {}

    public static boolean isAvailable() {
        return LIB_LOADED;
    }

    /**
     * @param fd UsbDeviceConnection.getFileDescriptor() of the opened RCM device.
     *           The fd stays owned by Java, the native side never closes it.
     * @return 0 on success, negative error code otherwise
     *         (-1 SUBMITURB, -2 DISCARDURB, -3 REAPURB, -4 wrong URB reaped, -5 out of memory).
     */
    public static native int smashNative(int fd);
}
