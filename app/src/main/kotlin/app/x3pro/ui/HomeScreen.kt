package app.x3pro.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.x3pro.R
import app.x3pro.connection.CarLink
import app.x3pro.connection.ConnectionPhase
import app.x3pro.connection.ConnectionSnapshot
import app.x3pro.connection.ConnectionStateHolder
import app.x3pro.connection.WirelessPhase
import app.x3pro.settings.AppSettings
import app.x3pro.ui.theme.Accent
import app.x3pro.ui.theme.Caution
import app.x3pro.ui.theme.Danger
import app.x3pro.ui.theme.OutlineSubtle
import app.x3pro.ui.theme.Positive
import app.x3pro.ui.theme.SurfaceCard
import app.x3pro.ui.theme.SurfaceCardHi
import app.x3pro.ui.theme.TextHi
import app.x3pro.ui.theme.TextLo

@Composable
fun connectionSnapshot(): State<ConnectionSnapshot> {
    val state = remember { mutableStateOf(ConnectionStateHolder.snapshot) }
    DisposableEffect(Unit) {
        val l: (ConnectionSnapshot) -> Unit = { state.value = it }
        ConnectionStateHolder.addListener(l)
        state.value = ConnectionStateHolder.snapshot
        onDispose { ConnectionStateHolder.removeListener(l) }
    }
    return state
}

data class HomeActions(
    val onConnectWireless: () -> Unit,
    val onSettings: () -> Unit,
    val onCarPreview: () -> Unit = {},
    val onStartServer: () -> Unit = {},
)

@Composable
fun HomeScreen(actions: HomeActions) {
    val snapshot by connectionSnapshot()
    val context = LocalContext.current
    val ui = statusUi(snapshot)

    // Hidden unlock for Settings > Advanced: 30 quick taps on the car status card.
    val taps = remember { intArrayOf(0) }
    val lastTap = remember { longArrayOf(0L) }
    val noRipple = remember { MutableInteractionSource() }

    val lifecycleOwner = LocalLifecycleOwner.current
    val resumeTick = remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick.value += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val btReady = remember(snapshot, resumeTick.value) {
        runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }.getOrDefault(false)
    }
    val wifiReady = remember(snapshot, resumeTick.value) {
        runCatching { context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true }.getOrDefault(false)
    }
    val gpsReady = remember(snapshot, resumeTick.value) {
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    val carTitle = remember(snapshot, resumeTick.value) {
        AppSettings.carHeaderTitle(context).ifBlank {
            AppSettings.defaultHeaderForModel(AppSettings.carModel(context))
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { inner ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar: App identity + car identity + Settings shortcut
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "LUN-Gx3pro",
                        style = MaterialTheme.typography.headlineMedium,
                        color = Accent,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        carTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextLo,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(SurfaceCard)
                        .border(1.dp, OutlineSubtle, CircleShape)
                        .clickable(onClick = actions.onSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        IconSettings,
                        contentDescription = stringResource(R.string.ui_home_tool_settings),
                        tint = TextHi,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            // Central Connection Card + Connect Button
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = BorderStroke(1.dp, ui.color.copy(alpha = 0.42f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(interactionSource = noRipple, indication = null) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        taps[0] = if (now - lastTap[0] > TAP_GAP_MS) 1 else taps[0] + 1
                        lastTap[0] = now
                        if (taps[0] >= UNLOCK_TAPS) {
                            taps[0] = 0
                            if (!app.x3pro.settings.SettingsActivity.isAdvancedUnlocked(context)) {
                                app.x3pro.settings.SettingsActivity.setAdvancedUnlocked(context)
                                android.widget.Toast.makeText(context, R.string.set_advanced_unlocked, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(92.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF091008))
                            .border(2.dp, ui.color.copy(alpha = 0.65f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_gx3_hero),
                            contentDescription = "LUN-Gx3pro",
                            modifier = Modifier.size(64.dp),
                        )
                        if (ui.busy) {
                            CircularProgressIndicator(
                                color = ui.color,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(88.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(ui.color.copy(alpha = 0.14f))
                            .border(1.dp, ui.color.copy(alpha = 0.45f), RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            ui.title,
                            color = ui.color,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    Text(
                        ui.subtitle,
                        color = TextLo,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(22.dp))

                    Button(
                        onClick = actions.onConnectWireless,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Accent,
                            contentColor = Color(0xFF0B0D0E),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                    ) {
                        Icon(IconWifi, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (snapshot.phase == ConnectionPhase.STREAMING) {
                                stringResource(R.string.ui_status_connected)
                            } else {
                                stringResource(R.string.ui_home_connect_wireless)
                            },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 3 Status Indicators: Bluetooth · Wi-Fi · Location
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatusIndicatorCard(
                    icon = IconBt,
                    label = stringResource(R.string.ui_chip_bt),
                    ready = btReady,
                    modifier = Modifier.weight(1f),
                )
                StatusIndicatorCard(
                    icon = IconWifi,
                    label = stringResource(R.string.ui_chip_wifi),
                    ready = wifiReady,
                    modifier = Modifier.weight(1f),
                )
                StatusIndicatorCard(
                    icon = IconGps,
                    label = stringResource(R.string.ui_chip_gps),
                    ready = gpsReady,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(20.dp))

            // Settings Menu Card (Car Preview & Setup Wizard live inside Settings)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(SurfaceCard)
                    .border(1.dp, OutlineSubtle, RoundedCornerShape(20.dp))
                    .clickable(onClick = actions.onSettings)
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(SurfaceCardHi)
                        .border(1.dp, Accent.copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(IconSettings, contentDescription = null, tint = Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.ui_home_tool_settings),
                        color = TextHi,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.ui_home_settings_sub),
                        color = TextLo,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(IconArrowRight, contentDescription = null, tint = TextLo, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun StatusIndicatorCard(
    icon: ImageVector,
    label: String,
    ready: Boolean,
    modifier: Modifier = Modifier,
) {
    val tint = if (ready) Positive else TextLo
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(SurfaceCard)
            .border(1.dp, if (ready) Positive.copy(alpha = 0.45f) else OutlineSubtle, RoundedCornerShape(18.dp))
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            color = if (ready) TextHi else TextLo,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            if (ready) "مفعّل" else "متوقف",
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private const val UNLOCK_TAPS = 30
private const val TAP_GAP_MS = 1500L

private data class StatusUi(val title: String, val subtitle: String, val color: Color, val icon: ImageVector, val busy: Boolean)

@Composable
private fun statusUi(s: ConnectionSnapshot): StatusUi {
    val car = s.carName ?: stringResource(R.string.ui_status_your_car)
    if (s.link == CarLink.WIRELESS) {
        return when (s.wireless) {
            WirelessPhase.SEARCHING -> StatusUi(stringResource(R.string.ui_status_searching, car), stringResource(R.string.ui_status_searching_sub), TextHi, IconWifi, true)
            WirelessPhase.CONNECTING -> StatusUi(stringResource(R.string.ui_status_connecting, car), stringResource(R.string.ui_status_over_wifi_direct), TextHi, IconWifi, true)
            WirelessPhase.RECONNECTING -> StatusUi(stringResource(R.string.ui_status_reconnecting_to, car), stringResource(R.string.ui_status_link_dropped), Caution, IconWifi, true)
            WirelessPhase.NOT_FOUND -> StatusUi(stringResource(R.string.ui_status_not_found, car), stringResource(R.string.ui_status_not_found_sub), Caution, IconError, false)
            WirelessPhase.FAILED -> StatusUi(stringResource(R.string.ui_status_failed), stringResource(R.string.ui_status_failed_sub), Danger, IconError, false)
            WirelessPhase.WIFI_OFF -> StatusUi(stringResource(R.string.ui_status_wifi_off), stringResource(R.string.ui_status_wifi_off_sub), Caution, IconError, false)
            WirelessPhase.IDLE -> if (s.phase == ConnectionPhase.STREAMING)
                StatusUi(stringResource(R.string.ui_status_connected), stringResource(R.string.ui_status_connected_wireless, car), Positive, IconCheckCircle, false)
            else StatusUi(stringResource(R.string.ui_status_connecting, car), stringResource(R.string.ui_status_over_wifi_direct), TextHi, IconWifi, true)
        }
    }
    return when (s.phase) {
        ConnectionPhase.STREAMING -> StatusUi(stringResource(R.string.ui_status_connected), stringResource(R.string.ui_status_connected_usb), Positive, IconCheckCircle, false)
        ConnectionPhase.ATTACHED -> StatusUi(stringResource(R.string.ui_status_cable_attached), stringResource(R.string.ui_status_starting_session), TextHi, IconCar, true)
        ConnectionPhase.RECONNECTING -> StatusUi(stringResource(R.string.ui_status_reconnecting), stringResource(R.string.ui_status_attempt, s.reconnectAttempts), Caution, IconCar, true)
        ConnectionPhase.SNIFFING -> StatusUi(stringResource(R.string.ui_status_diagnostic), stringResource(R.string.ui_status_bytes, s.bytesRead), TextHi, IconDiagnostics, true)
        ConnectionPhase.ERROR -> StatusUi(stringResource(R.string.ui_status_not_connected), s.lastError ?: stringResource(R.string.ui_status_error_generic), Danger, IconError, false)
        ConnectionPhase.DISCONNECTED -> StatusUi(stringResource(R.string.ui_status_not_connected), stringResource(R.string.ui_status_disconnected_sub), TextLo, IconPowerOff, false)
    }
}
