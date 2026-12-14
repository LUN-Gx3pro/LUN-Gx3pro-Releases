package app.x3pro.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.util.Log
import app.x3pro.connection.ConnectionPhase
import app.x3pro.connection.ConnectionStateHolder

/**
 * Fires when the phone is plugged into the car's USB port.
 *
 * CONFIRMED by RE pass 1 (internal protocol notes): the phone is the USB
 * *accessory*, the head unit is the *host* — so USB_ACCESSORY_ATTACHED is
 * the only action that actually arrives here on real hardware.
 *
 * This only records that the accessory is attached — it does NOT auto-start
 * the sniffer or the real protocol. The sniffer is a manual dev-tools action
 *; real protocol auto-start lands in Phase 3.
 */
class UsbAttachReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "UsbAttachReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.i(TAG, "onReceive: action=${intent.action}")
        if (intent.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED) return

        val accessory = androidx.core.content.IntentCompat.getParcelableExtra(
            intent,
            UsbManager.EXTRA_ACCESSORY,
            UsbAccessory::class.java,
        )
        if (accessory == null) {
            Log.w(TAG, "onReceive: ACTION_USB_ACCESSORY_ATTACHED with no EXTRA_ACCESSORY")
            return
        }

        Log.i(TAG, "onReceive: attached manufacturer=${accessory.manufacturer} model=${accessory.model} version=${accessory.version}")

        ConnectionStateHolder.update {
            it.copy(
                phase = ConnectionPhase.ATTACHED,
                accessoryManufacturer = accessory.manufacturer,
                accessoryModel = accessory.model,
            )
        }
    }
}
