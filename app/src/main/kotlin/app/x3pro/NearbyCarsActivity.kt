package app.x3pro

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.x3pro.diagnostics.DiagnosticLogger
import app.x3pro.service.UsbLinkForegroundService
import app.x3pro.settings.AppSettings
import app.x3pro.ui.IconArrowBack
import app.x3pro.ui.IconCar
import app.x3pro.ui.IconWifi
import app.x3pro.ui.theme.OutlineSubtle
import app.x3pro.ui.theme.X3ProTheme
import app.x3pro.ui.theme.Positive
import app.x3pro.ui.theme.SurfaceCard
import app.x3pro.ui.theme.SurfaceCardHi
import app.x3pro.ui.theme.TextHi
import app.x3pro.ui.theme.TextLo
import app.x3pro.wireless.NearbyDevice
import app.x3pro.wireless.RememberedCar
import app.x3pro.wireless.WirelessLink
import app.x3pro.wireless.listOrder
import java.net.InetAddress

/**
 * Picks the car for a wireless (Wi-Fi Direct) Android Auto session: a live
 * scan with its own [WirelessLink], remembered car first. Tapping a car hands
 * its address to [UsbLinkForegroundService], which runs the actual connect.
 */
class NearbyCarsActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }


    private var link: WirelessLink? = null
    private var peers by mutableStateOf(emptyList<NearbyDevice>())
    private var hint by mutableStateOf("")
    private var connecting by mutableStateOf(false)
    private var remembered: RememberedCar? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        remembered = AppSettings.wirelessCar(this)
        hint = getString(R.string.ui_nearby_hint_default)
        setContent {
            X3ProTheme { NearbyCarsScreen(peers, hint, connecting, remembered, onBack = { finish() }, onPick = ::connectTo) }
        }
        requestWirelessPermissions()
    }

    private fun requestWirelessPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) needed += android.Manifest.permission.NEARBY_WIFI_DEVICES
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            needed += android.Manifest.permission.ACCESS_FINE_LOCATION
        if (needed.isEmpty()) {
            startScan()
        } else if (needed.any { shouldShowRequestPermissionRationale(it) }) {
            android.app.AlertDialog.Builder(this)
                .setTitle("أذونات البحث اللاسلكي")
                .setMessage("يحتاج التطبيق إلى إذن الأجهزة القريبة والموقع للبحث عن سيارتك عبر Wi-Fi Direct.")
                .setPositiveButton(android.R.string.ok) { _, _ -> requestPermissions(needed.toTypedArray(), 42) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> hint = getString(R.string.ui_nearby_hint_permission) }
                .show()
        } else {
            requestPermissions(needed.toTypedArray(), 42)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) {
            startScan()
        } else {
            hint = getString(R.string.ui_nearby_hint_permission)
            val permanentlyDenied = permissions.isNotEmpty() && permissions.none { shouldShowRequestPermissionRationale(it) }
            if (permanentlyDenied) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("إذن البحث مرفوض")
                    .setMessage("تم رفض أذونات البحث بشكل دائم. فعّلها من إعدادات التطبيق للاتصال اللاسلكي بالسيارة.")
                    .setPositiveButton("فتح الإعدادات") { _, _ ->
                        startActivity(
                            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))
                        )
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun startScan() {
        if (link != null) return
        val l = WirelessLink(this, DiagnosticLogger(this, "wireless"), object : WirelessLink.Listener {
            override fun onPeers(found: List<NearbyDevice>) { if (!connecting) runOnUiThread { peers = listOrder(found, remembered) } }
            override fun onCarReachable(host: String, local: InetAddress?) {}
            override fun onGroupLost() {}
            override fun onWifiOff() { runOnUiThread { hint = getString(R.string.ui_nearby_hint_wifi_off) } }
        })
        link = l
        l.scan()
    }

    private fun connectTo(device: NearbyDevice) {
        connecting = true
        hint = getString(R.string.ui_nearby_connecting_to, device.name)
        link?.close(); link = null
        val intent = Intent(this, UsbLinkForegroundService::class.java)
            .setAction(UsbLinkForegroundService.ACTION_START_WIRELESS)
            .putExtra(UsbLinkForegroundService.EXTRA_CAR_ADDRESS, device.address)
            .putExtra(UsbLinkForegroundService.EXTRA_CAR_NAME, device.name)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        finish()
    }

    override fun onDestroy() {
        link?.close(); link = null
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NearbyCarsScreen(
    peers: List<NearbyDevice>,
    hint: String,
    connecting: Boolean,
    remembered: RememberedCar?,
    onBack: () -> Unit,
    onPick: (NearbyDevice) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ui_nearby_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(IconArrowBack, stringResource(R.string.ui_nearby_back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                if (peers.isEmpty() || connecting) CircularProgressIndicator(color = TextHi, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                else Icon(IconWifi, null, tint = TextLo, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(10.dp))
                Text(hint, style = MaterialTheme.typography.bodyMedium, color = TextLo)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(peers) { device ->
                    val isRemembered = remembered?.address?.equals(device.address, ignoreCase = true) == true
                    CarRow(device, isRemembered, enabled = !connecting) { onPick(device) }
                }
            }
        }
    }
}

@Composable
private fun CarRow(device: NearbyDevice, remembered: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Card(
        onClick = { if (enabled) onClick() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = if (remembered) BorderStroke(1.dp, OutlineSubtle) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(SurfaceCardHi),
                contentAlignment = Alignment.Center,
            ) {
                Icon(IconCar, null, tint = if (device.isCar) TextHi else TextLo, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (remembered) stringResource(R.string.ui_nearby_remembered, device.address) else device.address,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (remembered) Positive else TextLo,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (remembered) Text(stringResource(R.string.ui_nearby_saved), color = TextLo, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}
