package dev.reckless.dualtester;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;

/**
 * Receives Android's USB permission result using an explicit PendingIntent.
 * Relays the result to the foreground activity with a package-scoped broadcast.
 */
public class UsbPermissionReceiver extends BroadcastReceiver {
    private static final String ACTION_USB_PERMISSION = "dev.reckless.dualtester.USB_PERMISSION";
    private static final String ACTION_USB_PERMISSION_RESULT = "dev.reckless.dualtester.USB_PERMISSION_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_USB_PERMISSION.equals(intent.getAction())) return;

        UsbDevice device;
        if (Build.VERSION.SDK_INT >= 33) {
            device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        } else {
            device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
        }

        boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
        Intent result = new Intent(ACTION_USB_PERMISSION_RESULT);
        result.setPackage(context.getPackageName());
        result.putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, granted);
        if (device != null) result.putExtra(UsbManager.EXTRA_DEVICE, device);
        context.sendBroadcast(result);
    }
}
