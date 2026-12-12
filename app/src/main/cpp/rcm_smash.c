/*
    Copyright 2019-2026 Dmitry Isaenko

    This file is part of NS-USBloader.

    NS-USBloader is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    NS-USBloader is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with NS-USBloader.  If not, see <https://www.gnu.org/licenses/>.
    --
    Native "stack smash" for RCM payload injection on Android.
    Adapted from "JNI sources/linux/smashlib.c" of the desktop NS-USBloader:
    same control URB (GET_STATUS with wLength 0x7000), but the usbfs file
    descriptor is passed in from Java (UsbDeviceConnection.getFileDescriptor())
    because /dev/bus/usb/BBB/DDD can't be opened without root on Android.
    The fd is owned by Java - never close() it here.
*/

#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <linux/usbdevice_fs.h>
#include <linux/usb/ch9.h>
#include <errno.h>
#include <jni.h>
#include <android/log.h>

#define LOG_TAG "RcmSmash"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

/* Error codes returned to the Java layer */
#define ERR_SUBMIT      -1
#define ERR_DISCARD     -2
#define ERR_REAP        -3
#define ERR_WRONG_URB   -4
#define ERR_ALLOC       -5

JNIEXPORT jint JNICALL
Java_com_blogspot_developersu_ns_1usbloader_service_RcmSmash_smashNative
        (JNIEnv *jni_env, jclass this_class, jint fd) {
    (void) jni_env;
    (void) this_class;
    int ret_value;

    // One contiguous buffer, as usbdevfs expects for control URBs:
    // 8-byte setup packet followed by the 0x7000-byte data stage.
    size_t buf_len = 0x7000 + sizeof(struct usb_ctrlrequest);
    __u8 *buf = malloc(buf_len);
    if (buf == NULL)
        return ERR_ALLOC;

    struct usb_ctrlrequest *ctrl_req = (struct usb_ctrlrequest *) buf;
    ctrl_req->bRequestType = 0x82;
    ctrl_req->bRequest = USB_REQ_GET_STATUS;
    ctrl_req->wValue = 0;
    ctrl_req->wIndex = 0;
    ctrl_req->wLength = 0x7000;

    struct usbdevfs_urb urb;
    memset(&urb, 0, sizeof(urb));
    urb.type = USBDEVFS_URB_TYPE_CONTROL;
    urb.endpoint = USB_DIR_IN | 0;
    urb.buffer = buf;
    urb.buffer_length = buf_len;

    // Submit request.
    ret_value = ioctl(fd, USBDEVFS_SUBMITURB, &urb);
    if (ret_value != 0) {
        LOGE("SUBMITURB failed: %d (%s)", errno, strerror(errno));
        free(buf);
        return ERR_SUBMIT;
    }
    // Wait 1/4 sec. Payload fires during this window - the NS (re)starts right here if everything went fine.
    usleep(250000);

    // Let's pick the reply (everybody does it, right? In non-blocking manner.)
    // NOTE: REAPURB* takes the address of a *pointer* variable; the kernel
    // writes the user-space address of the completed URB into it.
    struct usbdevfs_urb *reaped = NULL;
    ret_value = ioctl(fd, USBDEVFS_REAPURBNDELAY, &reaped);
    if (ret_value < 0 && errno == EAGAIN) {
        // Weird.. so much time left. Let's cancel it!
        ret_value = ioctl(fd, USBDEVFS_DISCARDURB, &urb);
        if (ret_value != 0) {
            LOGE("DISCARDURB failed: %d (%s)", errno, strerror(errno));
            // The URB is still in flight and the kernel may complete it against
            // 'buf' later. Freeing it here is a use-after-free in the kernel's
            // favour - leak the buffer (28 KiB, once per failed injection) instead.
            return ERR_DISCARD;
        }
        // And wait a bit more..
        usleep(40000);
        // And try to pick reply. Yes, it's still possible. See /usr/src/linux/drivers/usb/core/devio.c
        ret_value = ioctl(fd, USBDEVFS_REAPURBNDELAY, &reaped);
    }
    if (ret_value < 0) {
        LOGE("REAPURBNDELAY failed: %d (%s)", errno, strerror(errno));
        // Same story as above: the discarded URB's completion may still be pending.
        return ERR_REAP;
    }

    free(buf);

    // The kernel hands back the address we passed to SUBMITURB.
    return (reaped == &urb) ? 0 : ERR_WRONG_URB;
}
