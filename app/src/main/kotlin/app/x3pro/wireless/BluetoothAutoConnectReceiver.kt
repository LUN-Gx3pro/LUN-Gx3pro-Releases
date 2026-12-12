package app.x3pro.wireless

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import app.x3pro.connection.ConnectionPhase
import app.x3pro.connection.ConnectionStateHolder
import app.x3pro.connection.WirelessPhase
import app.x3pro.service.UsbLinkForegroundService
import app.x3pro.settings.AppSettings

class BluetoothAutoConnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val savedCar = AppSettings.wirelessCar(context) ?: return
        val registeredBt = AppSettings.carBluetoothAddress(context)
        val device = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

        if (action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
            if (registeredBt != null && device?.address.equals(registeredBt, ignoreCase = true)) {
                Log.i("BtAutoConnect", "Registered car BT disconnected -- stopping wireless session")
                runCatching {
                    context.startService(
                        Intent(context, UsbLinkForegroundService::class.java)
                            .setAction(UsbLinkForegroundService.ACTION_STOP)
                    )
                }
            }
            return
        }

        val isAclConnect = action == BluetoothDevice.ACTION_ACL_CONNECTED
        val isProfileConnect = (action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ||
            action == BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED) &&
            intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED

        if (!isAclConnect && !isProfileConnect) return
        if (isAclConnect && registeredBt == null) return
        if (registeredBt != null && !device?.address.equals(registeredBt, ignoreCase = true)) return

        val snap = ConnectionStateHolder.snapshot
        if (snap.phase == ConnectionPhase.STREAMING) return
        val alreadySearching = snap.wireless == WirelessPhase.SEARCHING || snap.wireless == WirelessPhase.CONNECTING
        if (alreadySearching && registeredBt == null) return

        Log.i("BtAutoConnect", "Car BT connected ($action) -- starting wireless for ${savedCar.name}")
        val serviceIntent = Intent(context, UsbLinkForegroundService::class.java)
            .setAction(UsbLinkForegroundService.ACTION_START_WIRELESS)
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(serviceIntent)
            else context.startService(serviceIntent)
        }.onFailure { Log.w("BtAutoConnect", "Could not start foreground service", it) }
    }
}
