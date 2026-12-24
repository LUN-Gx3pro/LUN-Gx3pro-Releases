package app.x3pro

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import app.x3pro.connection.ConnectionStateHolder
import app.x3pro.onboarding.OnboardingActivity
import app.x3pro.service.UsbLinkForegroundService
import app.x3pro.settings.SettingsActivity

/**
 * Placeholder entry point. Real bring-up flow (MediaProjection capture, USB
 * transport) lands once the CarbitLink wire protocol is confirmed — see
 * internal protocol notes. The buttons below are all real and usable today;
 * everything else in the app is still a stub.
 */
class MainActivity : androidx.activity.ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }


    companion object {
        private const val TAG = "MainActivity"
        private const val PREF_ONBOARDING_SHOWN = "onboarding_shown"
        private const val PREF_FREE_NOTICE_LAST_SHOWN = "free_app_notice_last_shown_ms"
        private const val PREF_LEGAL_ACCEPTED = "legal_disclaimer_accepted_v1"
        /** The free-app / anti-scam notice reappears once this much time has passed. */
        private const val FREE_NOTICE_INTERVAL_MS = 3L * 24 * 60 * 60 * 1000 // 3 days
    }

    override fun onResume() {
        super.onResume()
        // Visible now: let a running link service add the microphone type (assistant with screen off).
        app.x3pro.service.UsbLinkForegroundService.promoteMic(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!app.x3pro.security.AppIntegrityGuard.isIntact(this)) {
            Toast.makeText(this, "تنبيه أمني: توقيع التطبيق غير صالح أو تم التلاعب بالملف.", Toast.LENGTH_LONG).show()
            finishAffinity()
            return
        }
        Log.d(TAG, "onCreate: launch intent action=${intent?.action}")
        app.x3pro.diagnostics.CrashMarker.consumeLastCrash(this)?.let { summary ->
            Toast.makeText(this, getString(R.string.ui_main_restarted_after_crash, summary), Toast.LENGTH_LONG).show()
        }
        app.x3pro.update.UpdateChecker.checkIfDue(this)
        val prefs = getPreferences(MODE_PRIVATE)
        val lastNotice = prefs.getLong(PREF_FREE_NOTICE_LAST_SHOWN, 0L)
        val showLegal = androidx.compose.runtime.mutableStateOf(
            !prefs.getBoolean(PREF_LEGAL_ACCEPTED, false)
        )
        val showFreeNotice = androidx.compose.runtime.mutableStateOf(
            System.currentTimeMillis() - lastNotice >= FREE_NOTICE_INTERVAL_MS
        )
        setContent {
            app.x3pro.ui.theme.X3ProTheme {
                if (showLegal.value) {
                    app.x3pro.ui.LegalDisclaimerDialog(onAccept = {
                        prefs.edit().putBoolean(PREF_LEGAL_ACCEPTED, true).apply()
                        showLegal.value = false
                        if (!showLegal.value && !showFreeNotice.value) maybeShowOnboarding()
                    })
                } else if (showFreeNotice.value) {
                    app.x3pro.ui.FreeAppNoticeDialog(onDismiss = {
                        prefs.edit().putLong(PREF_FREE_NOTICE_LAST_SHOWN, System.currentTimeMillis()).apply()
                        showFreeNotice.value = false
                        maybeShowOnboarding()
                    })
                }
                app.x3pro.ui.HomeScreen(
                    app.x3pro.ui.HomeActions(
                        onConnectWireless = {
                            val saved = app.x3pro.settings.AppSettings.wirelessCar(this@MainActivity)
                            if (saved != null) {
                                val wi = Intent(this@MainActivity, app.x3pro.service.UsbLinkForegroundService::class.java)
                                    .setAction(app.x3pro.service.UsbLinkForegroundService.ACTION_START_WIRELESS)
                                startForegroundService(wi)
                                android.widget.Toast.makeText(this@MainActivity, "جاري الاتصال بـ ${saved.name}...", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                open(NearbyCarsActivity::class.java)
                            }
                        },
                        onSettings = { open(SettingsActivity::class.java) },
                        onCarPreview = { open(app.x3pro.video.CarPreviewActivity::class.java) },
                        onStartServer = {},
                    ),
                )
            }
        }
        // On first launch the onboarding waits until the free-app notice is dismissed.
        if (!showLegal.value && !showFreeNotice.value) maybeShowOnboarding()
        // TPMS listens to external BLE tire sensors; ask once on Android 12+.
        if (android.os.Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(
                    android.Manifest.permission.BLUETOOTH_SCAN,
                    android.Manifest.permission.BLUETOOTH_CONNECT,
                ), 9
            )
        }
        maybeAutoStartOnAttach(intent)
        if (intent?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED &&
            app.x3pro.settings.AppSettings.wirelessCar(this) != null &&
            app.x3pro.connection.ConnectionStateHolder.snapshot.phase == app.x3pro.connection.ConnectionPhase.DISCONNECTED &&
            app.x3pro.connection.ConnectionStateHolder.snapshot.wireless == app.x3pro.connection.WirelessPhase.IDLE
        ) {
            val wirelessIntent = Intent(this, app.x3pro.service.UsbLinkForegroundService::class.java)
                .setAction(app.x3pro.service.UsbLinkForegroundService.ACTION_START_WIRELESS)
            startForegroundService(wirelessIntent)
        }
        if (intent?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED &&
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            // The car asks the phone for GPS (its own nav/clock), plus weather on the home screen.
            val perms = arrayOf(
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION,
            )
            if (shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("إذن الموقع الجغرافي")
                    .setMessage("يحتاج التطبيق إلى إذن الموقع لتزويد شاشة السيارة بإحداثيات GPS وعرض الطقس المحلي.")
                    .setPositiveButton(android.R.string.ok) { _, _ -> requestPermissions(perms, 8) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } else {
                requestPermissions(perms, 8)
            }
        }
    }

    /**
     * Auto-starts the ADB handshake probe, but ONLY when this Activity was
     * actually launched by the USB_ACCESSORY_ATTACHED intent -- i.e. only
     * when the user picked X3Pro in Android's resolver chooser. This is
     * the fix for the previous attempt (internal protocol notes): wiring this to
     * UsbAttachReceiver instead fired on EVERY attach regardless of which
     * app was chosen, racing against CarbitLink even when CarbitLink was
     * picked. MainActivity only ever gets this intent when X3Pro is the
     * one chosen, so there's no race with CarbitLink anymore.
     */
    /**
     * Debug-build-only headless entry point for the AA TLS receiver, so it can
     * be driven over adb rather than by tapping Developer Tools:
     *
     *   adb shell am start -n app.x3pro/.MainActivity --es aa_tls start \
     *       [--es aa_mode dial|listen] [--es aa_role server|client|auto] \
     *       [--ei aa_port 5277] [--es aa_host 127.0.0.1]
     *
     *   adb shell am start -n app.x3pro/.MainActivity --es aa_tls stop
     *
     * Refuses to do anything outside a debuggable build, so a release APK
     * can't be poked into opening a listener from the shell.
     */

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 8 && grantResults.isNotEmpty() && grantResults.all { it != android.content.pm.PackageManager.PERMISSION_GRANTED }) {
            val permanentlyDenied = !shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)
            if (permanentlyDenied) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("إذن الموقع مطلوب")
                    .setMessage("تم رفض إذن الموقع بشكل دائم. يمكنك تفعيله من إعدادات التطبيق لتعمل خدمة الطقس وGPS السيارة.")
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

    private fun maybeAutoStartOnAttach(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED) return
        val accessory = androidx.core.content.IntentCompat.getParcelableExtra(
            intent,
            UsbManager.EXTRA_ACCESSORY,
            UsbAccessory::class.java,
        ) ?: return
        Log.i(TAG, "maybeAutoStartOnAttach: launched via attach intent, starting car session")
        val serviceIntent = Intent(this, UsbLinkForegroundService::class.java)
            .setAction(UsbLinkForegroundService.ACTION_START_SESSION)
            .putExtra(UsbManager.EXTRA_ACCESSORY, accessory)
        startForegroundService(serviceIntent)
    }

    // When the app is already running, picking it in the USB chooser delivers
    // the attach intent here instead of onCreate.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Log.i(TAG, "onNewIntent: action=${intent.action}")
        maybeAutoStartOnAttach(intent)
    }

    private fun maybeShowOnboarding() {
        val prefs = getPreferences(MODE_PRIVATE)
        if (app.x3pro.settings.AppSettings.setupWizardDone(this)) return
        if (prefs.getBoolean(PREF_ONBOARDING_SHOWN, false)) {
            app.x3pro.settings.AppSettings.setSetupWizardDone(this, true)
            return
        }
        prefs.edit().putBoolean(PREF_ONBOARDING_SHOWN, true).apply()
        startActivity(Intent(this, OnboardingActivity::class.java))
    }

    private fun open(activity: Class<*>) {
        startActivity(Intent(this, activity))
    }
}
