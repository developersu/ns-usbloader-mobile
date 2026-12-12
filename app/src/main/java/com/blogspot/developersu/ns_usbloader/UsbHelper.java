package com.blogspot.developersu.ns_usbloader;

import static com.blogspot.developersu.ns_usbloader.NsConstants.REQUEST_NS_ACCESS_INTENT;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

public class UsbHelper implements Parcelable {

    public static final Creator<UsbHelper> CREATOR = new Creator<>() {
        @Override
        public UsbHelper createFromParcel(Parcel parcel) {
            return new UsbHelper(parcel);
        }

        @Override
        public UsbHelper[] newArray(int size) {
            return new UsbHelper[size];
        }
    };

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel parcel, int i) {
        parcel.writeParcelable(ns, 0);
    }

    // Awoo/GoldLeaf
    private static final int HOMEWEBREW_VID = 0x057e;
    private static final int HOMEWEBREW_PID = 0x3000;
    // RCM
    private static final int RCM_VID = 0x0955;
    private static final int RCM_PID = 0x7321;

    private UsbDevice ns;
    private UsbManager usbManager;

    /**
     * True for a NS sitting in RCM mode (the device RcmActivity injects into).
     * */
    public static boolean isRcmDevice(UsbDevice device) {
        return device != null
                && device.getVendorId() == RCM_VID
                && device.getProductId() == RCM_PID;
    }

    private UsbHelper(Parcel parcel) {
        ns = parcel.readParcelable(UsbDevice.class.getClassLoader());
    }

    public UsbHelper(Context context, UsbDevice ns) {
        this.usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        this.ns = ns;
    }

    private static boolean matchesProtocol(UsbDevice device, int protocol) {
        if (device == null)
            return false;
        if (protocol == NsConstants.PROTO_RCM_USB)
            return device.getVendorId() == RCM_VID && device.getProductId() == RCM_PID;
        return device.getVendorId() == HOMEWEBREW_VID && device.getProductId() == HOMEWEBREW_PID;
    }

    /**
     * Returns the connected NS device suitable for the given protocol (or null).
     * */
    public UsbDevice get(int protocol) {
        if (! matchesProtocol(ns, protocol)) {
            ns = null;
            for (UsbDevice device : usbManager.getDeviceList().values()) {
                if (matchesProtocol(device, protocol)) {
                    ns = device;
                    break;
                }
            }
        }
        return ns;
    }

    public void restoreState(Context context) {
        this.usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
    }

    public void setNsDetached() {
        ns = null;
    }

    /**
     * Checks permission and requests if needed
     * @return false if permission granted, otherwise false
     * */
    public boolean isNotHavePermission(Context context) {
        if (usbManager.hasPermission(ns))
            return false;

        usbManager.requestPermission(ns,
                PendingIntent.getBroadcast(context,
                        0,
                        new Intent(REQUEST_NS_ACCESS_INTENT),
                        PendingIntent.FLAG_IMMUTABLE));
        return true;
    }
}