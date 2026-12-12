package com.blogspot.developersu.ns_usbloader;

import static android.Manifest.permission.POST_NOTIFICATIONS;
import static com.blogspot.developersu.ns_usbloader.NsConstants.NSS_CONTENT_LIST;
import static com.blogspot.developersu.ns_usbloader.NsConstants.NSS_FINAL_TOAST_DURATION;
import static com.blogspot.developersu.ns_usbloader.NsConstants.NSS_FINAL_TOAST_TEXT;
import static com.blogspot.developersu.ns_usbloader.NsConstants.NSS_NS_DEVICE;
import static com.blogspot.developersu.ns_usbloader.NsConstants.NSS_PROTOCOL;
import static com.blogspot.developersu.ns_usbloader.NsConstants.NS_PROGRESS;
import static com.blogspot.developersu.ns_usbloader.NsConstants.PROTO_RCM_USB;
import static com.blogspot.developersu.ns_usbloader.NsConstants.REQUEST_NS_ACCESS_INTENT;
import static com.blogspot.developersu.ns_usbloader.NsConstants.SERVICE_TRANSFER_TASK_FINISHED_INTENT;
import static com.blogspot.developersu.ns_usbloader.NsConstants.SERVICE_TRANSFER_TASK_PROGRESS_INTENT;
import static com.blogspot.developersu.ns_usbloader.NsUtils.getCuteSize;
import static com.blogspot.developersu.ns_usbloader.NsUtils.getFileNameFromUri;
import static com.blogspot.developersu.ns_usbloader.NsUtils.getFileSizeFromUri;
import static com.blogspot.developersu.ns_usbloader.NsUtils.nsSnack;
import static com.blogspot.developersu.ns_usbloader.service.TransferService.ACTION_START_TRANSFER;
import static java.util.Objects.requireNonNull;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.blogspot.developersu.ns_usbloader.model.RcmPayloadStorage;
import com.blogspot.developersu.ns_usbloader.service.RcmPayload;
import com.blogspot.developersu.ns_usbloader.service.TransferService;
import com.blogspot.developersu.ns_usbloader.view.NSPElement;
import com.blogspot.developersu.ns_usbloader.view.NsMainIntentFilter;

import java.util.ArrayList;
import java.util.List;

public class RcmActivity extends AppCompatActivity {

    public static final boolean IS_AFTER_KIT_KAT = Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT;

    private UsbHelper usbHelper;
    private TextView payloadTextView;
    private TextView statusTextView;
    private Button selectPayloadBtn;
    private Button recentsBtn;
    private Button sendPayloadBtn;
    private ProgressBar progressBar;
    private RcmPayloadStorage storage;
    private NSPElement payloadElement;
    private BroadcastReceiver innerBroadcastReceiver;
    private boolean waitingForPermission;
    /**
     * Guards against auto-send retry loops: RCM restarts the NS, which may re-enumerate in RCM
     * and re-fire ATTACHED. One auto-send per payload per session.
     */
    private String autoSentPayloadUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_rcm);
        setSupportActionBar(findViewById(R.id.toolbar));
        requireNonNull(getSupportActionBar()).setDisplayHomeAsUpEnabled(true);

        storage = new RcmPayloadStorage(getSharedPreferences("NSUSBloader", MODE_PRIVATE));
        payloadElement = storage.loadCurrent();

        payloadTextView = findViewById(R.id.rcmPayloadTV);
        statusTextView = findViewById(R.id.rcmStatusTV);
        selectPayloadBtn = findViewById(R.id.rcmSelectBtn);
        recentsBtn = findViewById(R.id.rcmRecentsBtn);
        sendPayloadBtn = findViewById(R.id.rcmSendBtn);
        progressBar = findViewById(R.id.rcmProgressBar);

        usbHelper = new UsbHelper(this, null);

        ActivityResultLauncher<Intent> pickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                activityResult -> {
                    if (activityResult.getResultCode() != Activity.RESULT_OK || activityResult.getData() == null)
                        return;
                    Uri uri = activityResult.getData().getData();
                    if (uri != null)
                        setPayload(uri);
                });

        selectPayloadBtn.setOnClickListener(e -> {
            Intent fileChooser;
            if (IS_AFTER_KIT_KAT)
                fileChooser = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            else // older versions doesn't support ACTION_OPEN_DOCUMENT
                fileChooser = new Intent(Intent.ACTION_GET_CONTENT);
            fileChooser.addCategory(Intent.CATEGORY_OPENABLE);
            fileChooser.setType("application/octet-stream");
            pickerLauncher.launch(
                    Intent.createChooser(fileChooser, getString(R.string.rcm_select_payload_btn)));
        });
        recentsBtn.setOnClickListener(e -> showRecentsDialog());

        updatePayloadText();
        updateSendBtnState();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyDeviceFromIntent(intent);
        maybeAutoSend();
    }

    @Override
    protected void onResume() {
        super.onResume();
        innerBroadcastReceiver = new InnerBroadcastReceiver();
        ContextCompat.registerReceiver(this, innerBroadcastReceiver, new NsMainIntentFilter(),
                ContextCompat.RECEIVER_EXPORTED);
        applyDeviceFromIntent(getIntent());
        blockUI(TransferService.isActive());
        maybeAutoSend();
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(innerBroadcastReceiver);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home)
            finish();
        return true;
    }

    private void applyDeviceFromIntent(Intent intent) {
        UsbDevice device = intent != null ? intent.getParcelableExtra(UsbManager.EXTRA_DEVICE) : null;
        usbHelper = new UsbHelper(this, device);
    }

    private void setPayload(Uri uri) {
        String fileName = getFileNameFromUri(uri, this);
        long fileSize = getFileSizeFromUri(uri, this);

        if (fileName == null || fileSize <= 0) {
            nsSnack(findViewById(android.R.id.content), getString(R.string.popup_incorrect_file));
            return;
        }
        if (fileSize < RcmPayload.MIN_PAYLOAD_FILE_SIZE || fileSize > RcmPayload.MAX_PAYLOAD_FILE_SIZE) {
            nsSnack(findViewById(android.R.id.content), getString(R.string.rcm_err_payload_size,
                    RcmPayload.MIN_PAYLOAD_FILE_SIZE, RcmPayload.MAX_PAYLOAD_FILE_SIZE));
            return;
        }

        persistUriPermission(uri);
        payloadElement = new NSPElement(uri, fileName, fileSize);
        storage.saveCurrent(payloadElement);
        storage.pushRecent(uri.toString());
        statusTextView.setVisibility(View.GONE);
        updatePayloadText();
        updateSendBtnState();
    }

    private void persistUriPermission(Uri uri) {
        if (!IS_AFTER_KIT_KAT)
            return;
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Provider doesn't grant persistable permissions (e.g. ACTION_GET_CONTENT path);
            // the access stays valid while the app process is alive.
        }
    }

    private void showRecentsDialog() {
        List<String> recents = storage.loadRecents();
        if (recents.isEmpty()) {
            nsSnack(findViewById(android.R.id.content), getString(R.string.rcm_no_recents));
            return;
        }

        String[] entries = new String[recents.size() + 1];
        for (int i = 0; i < recents.size(); i++) {
            Uri uri = Uri.parse(recents.get(i));
            String name = getFileNameFromUri(uri, this);
            entries[i] = name != null ? name : uri.getLastPathSegment();
        }
        entries[recents.size()] = getString(R.string.rcm_clear_recents);

        new AlertDialog.Builder(this)
                .setTitle(R.string.rcm_recents_dialog_title)
                .setItems(entries, (dialog, which) -> {
                    if (which == recents.size())
                        storage.clearRecents();
                    else
                        useRecent(recents.get(which));
                })
                .show();
    }

    private void useRecent(String uriString) {
        Uri uri = Uri.parse(uriString);
        persistUriPermission(uri);

        String name = getFileNameFromUri(uri, this);
        long size = getFileSizeFromUri(uri, this);
        if (name == null || size <= 0) {
            nsSnack(findViewById(android.R.id.content), getString(R.string.rcm_err_recent_expired));
            return;
        }

        payloadElement = new NSPElement(uri, name, size);
        storage.saveCurrent(payloadElement);
        storage.pushRecent(uriString);
        statusTextView.setVisibility(View.GONE);
        updatePayloadText();
        updateSendBtnState();
    }

    private void updatePayloadText() {
        if (payloadElement == null) {
            payloadTextView.setText(R.string.rcm_no_payload);
            return;
        }
        payloadTextView.setText(getString(R.string.rcm_payload_fmt,
                payloadElement.getFilename(),
                getCuteSize(payloadElement.getSize())));
    }

    private void sendPayload() {
        if (requestNotificationsPermission())
            return;

        if (payloadElement == null) {
            nsSnack(findViewById(android.R.id.content), getString(R.string.rcm_err_no_payload_selected));
            return;
        }

        UsbDevice device = usbHelper.get(PROTO_RCM_USB);
        if (device == null) {
            NsUtils.getAlertWindow(this,
                    getString(R.string.popup_error),
                    getString(R.string.ns_not_found_in_connected));
            return;
        }
        if (usbHelper.isNotHavePermission(this)) {
            // Permission dialog is up; the REQUEST_NS_ACCESS_INTENT broadcast resumes the send.
            waitingForPermission = true;
            return;
        }

        ArrayList<NSPElement> toSend = new ArrayList<>();
        toSend.add(payloadElement);
        autoSentPayloadUri = payloadElement.getUri().toString();
        startService(new Intent(this, TransferService.class)
                .setAction(ACTION_START_TRANSFER)
                .putExtra(NSS_CONTENT_LIST, toSend)
                .putExtra(NSS_PROTOCOL, PROTO_RCM_USB)
                .putExtra(NSS_NS_DEVICE, device));
        blockUI(true);
    }

    private void maybeAutoSend() {
        if (TransferService.isActive() || payloadElement == null)
            return;
        if (payloadElement.getUri().toString().equals(autoSentPayloadUri))
            return; // already auto-sent this payload in this session
        if (!getSharedPreferences("NSUSBloader", MODE_PRIVATE).getBoolean("SAutoRcm", false))
            return;
        if (usbHelper.get(PROTO_RCM_USB) == null)
            return;
        sendPayload();
    }

    private void updateSendBtnState() {
        sendPayloadBtn.setEnabled(payloadElement != null);
    }

    private void blockUI(boolean shouldBlock) {
        selectPayloadBtn.setEnabled(!shouldBlock);
        recentsBtn.setEnabled(!shouldBlock);
        Drawable sendBtnDrawable = ContextCompat.getDrawable(this, shouldBlock ?
                R.drawable.ic_cancel :
                R.drawable.ic_upload_btn);
        sendPayloadBtn.setCompoundDrawablesWithIntrinsicBounds(
                null, sendBtnDrawable, null, null);

        if (shouldBlock) {
            sendPayloadBtn.setText(R.string.interrupt_btn);
            sendPayloadBtn.setOnClickListener(view ->
                    stopService(new Intent(this, TransferService.class)));
            progressBar.setVisibility(ProgressBar.VISIBLE);
            progressBar.setIndeterminate(true);
            sendPayloadBtn.setEnabled(true);
            statusTextView.setVisibility(View.GONE);
            return;
        }
        sendPayloadBtn.setText(R.string.rcm_send_btn);
        sendPayloadBtn.setOnClickListener(view -> sendPayload());
        progressBar.setVisibility(ProgressBar.INVISIBLE);
        updateSendBtnState();
    }

    private boolean requestNotificationsPermission() {
        if (!MainActivity.IS_AFTER_TIRAMISU)
            return false;

        if (ActivityCompat.checkSelfPermission(this, POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            return false;

        if (shouldShowRequestPermissionRationale(POST_NOTIFICATIONS))
            nsSnack(getWindow().getDecorView(), getString(R.string.application_needs_notifications));
        else
            ActivityCompat.requestPermissions(this, new String[]{POST_NOTIFICATIONS}, 1);

        return true;
    }

    /**
     * Handle broadcast intents (USB attach/detach, permission result, service progress/result)
     */
    private class InnerBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent.getAction() == null)
                return;

            switch (intent.getAction()) {
                case UsbManager.ACTION_USB_DEVICE_ATTACHED:
                    applyDeviceFromIntent(intent);
                    maybeAutoSend();
                    break;
                case UsbManager.ACTION_USB_DEVICE_DETACHED:
                    UsbDevice detached = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                    if (UsbHelper.isRcmDevice(detached)) { // any other gadget unplugging must not abort a running injection
                        usbHelper.setNsDetached();
                        stopService(new Intent(context, TransferService.class));
                    }
                    break;
                case REQUEST_NS_ACCESS_INTENT:
                    if (!intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        waitingForPermission = false; // don't let a later grant resume a dead request
                        NsUtils.getAlertWindow(context,
                                getString(R.string.popup_error),
                                getString(R.string.application_needs_usb));
                    }
                    else if (waitingForPermission) {
                        waitingForPermission = false;
                        sendPayload();
                    }
                    else {
                        maybeAutoSend();
                    }
                    break;
                case SERVICE_TRANSFER_TASK_PROGRESS_INTENT:
                    int value = intent.getIntExtra(NS_PROGRESS, -1);
                    if (value < 0)
                        progressBar.setIndeterminate(true);
                    else {
                        progressBar.setIndeterminate(false);
                        progressBar.setProgress(value);
                    }
                    break;
                case SERVICE_TRANSFER_TASK_FINISHED_INTENT:
                    ArrayList<NSPElement> resultElements = intent.getParcelableArrayListExtra(NSS_CONTENT_LIST);
                    String toastMessage = intent.getStringExtra(NSS_FINAL_TOAST_TEXT);
                    int toastDuration = intent.getIntExtra(NSS_FINAL_TOAST_DURATION, Toast.LENGTH_SHORT);
                    blockUI(false);
                    showResult(resultElements, toastMessage);
                    if (toastMessage != null)
                        Toast.makeText(context, toastMessage, toastDuration).show();
                    break;
            }
        }
    }

    private void showResult(ArrayList<NSPElement> resultElements, String toastMessage) {
        // RcmPayload sets the element status only on success; errors come as toastMessage.
        boolean success = false;
        if (resultElements != null && payloadElement != null) {
            for (NSPElement element : resultElements) {
                if (element.getUri().equals(payloadElement.getUri())) {
                    payloadElement.setStatus(element.getStatus());
                    success = !element.getStatus().isEmpty();
                }
            }
        }

        statusTextView.setText(success ?
                payloadElement.getStatus() :
                (toastMessage != null ? toastMessage : getString(R.string.transfers_service_stopped)));
        statusTextView.setTextColor(ContextCompat.getColor(this, success ?
                android.R.color.holo_green_dark :
                android.R.color.holo_red_dark));
        statusTextView.setVisibility(View.VISIBLE);
        updatePayloadText();
    }
}