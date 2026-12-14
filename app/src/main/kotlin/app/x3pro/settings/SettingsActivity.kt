package app.x3pro.settings

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import app.x3pro.R
import app.x3pro.video.CarHomePresentation
import app.x3pro.video.ThemePackManager

class SettingsActivity : AppCompatActivity(), PreferenceFragmentCompat.OnPreferenceStartScreenCallback {
    companion object {
        /** Advanced settings stay hidden until unlocked by tapping the home status 30 times. */
        private const val PREF_ADVANCED_UNLOCKED = "advanced_unlocked"
        fun isAdvancedUnlocked(context: android.content.Context) =
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_ADVANCED_UNLOCKED, false)
        fun setAdvancedUnlocked(context: android.content.Context) =
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(PREF_ADVANCED_UNLOCKED, true).apply()
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(android.R.id.content, RootPreferenceFragment())
                .commit()
        }
    }

    /** Opens a nested <PreferenceScreen> (e.g. "Advanced") as its own page, with Back returning to the main list. */
    override fun onPreferenceStartScreen(caller: PreferenceFragmentCompat, pref: androidx.preference.PreferenceScreen): Boolean {
        val fragment = RootPreferenceFragment().apply {
            arguments = Bundle().apply { putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, pref.key) }
        }
        supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .addToBackStack(pref.key)
            .commit()
        return true
    }

    class RootPreferenceFragment : PreferenceFragmentCompat() {

        // AA has no mid-session resolution/DPI renegotiation (confirmed --
        // see internal protocol notes): the only way a changed setting here takes
        // effect on an already-running AA session is a full reconnect,
        // which CarSession arms app.x3pro.aa.AaReconnectBus to do.
        private val videoSettingKeys = setOf(
            "car_orientation", "video_resolution_mode", "video_resolution_custom_width",
            "video_resolution_custom_height", "video_frame_rate", "video_dpi_auto", "video_dpi_manual",
            "aa_auto_crop", "video_downscale_720p", "aa_direct_video",
        )
        private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // The car-side settings screen already did this; the phone settings never applied these live.
            when (key) {
                "wake_word_enabled", "voice_mic_source" ->
                    if (app.x3pro.video.VoiceOverlayController.hasSession())
                        app.x3pro.video.VoiceOverlayController.refreshWakeWordState(requireContext().applicationContext)
                "show_voice_dock", "show_voice_text" -> app.x3pro.video.VoiceOverlayController.refreshDock()
                "icon_theme", "icon_shape" -> CarHomePresentation.notifyBackgroundChanged()
            }
            if (key in videoSettingKeys) {
                updateDpiSummary()
            }
        }

        override fun onResume() {
            super.onResume()
            updateYouTubeSummary()
            updatePrayerSummary()
            preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(prefsListener)
        }

        override fun onPause() {
            preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(prefsListener)
            super.onPause()
        }

        private val pickBackground = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = requireContext().applicationContext
            Thread {
                // Downscale so a 50 MP photo doesn't blow up memory on every car connect.
                val ok = runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    var sample = 1
                    while (bounds.outWidth / sample > 2560 || bounds.outHeight / sample > 2560) sample *= 2
                    val bmp = ctx.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                    } ?: error("decode failed")
                    AppSettings.saveCustomWallpaper(ctx, bmp)
                }.isSuccess
                if (ok) CarHomePresentation.notifyBackgroundChanged()
                activity?.runOnUiThread {
                    Toast.makeText(ctx, if (ok) R.string.set_toast_background_set else R.string.set_toast_background_failed, Toast.LENGTH_SHORT).show()
                    updateBackgroundSummary()
                }
            }.start()
        }

        private val pickThemePack = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = requireContext().applicationContext
            Toast.makeText(ctx, "جارٍ استيراد الحزمة...", Toast.LENGTH_SHORT).show()
            Thread {
                val res = ctx.contentResolver.openInputStream(uri)?.use {
                    ThemePackManager.importFromStream(ctx, it)
                } ?: ThemePackManager.ImportResult(ok = false, error = "تعذر فتح الملف")
                if (res.ok) CarHomePresentation.notifyBackgroundChanged()
                activity?.runOnUiThread {
                    if (res.ok) {
                        val msg = buildString {
                            append("تم تثبيت: ").append(res.packName ?: "الحزمة")
                            if (res.iconCount > 0) append(" (").append(res.iconCount).append(" أيقونات)")
                            if (res.wallpaperCount > 0) append(" (+").append(res.wallpaperCount).append(" خلفية)")
                        }
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        refreshIconThemeEntries()
                        updateBackgroundSummary()
                    } else {
                        Toast.makeText(ctx, "فشل الاستيراد: ${res.error}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }

        override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            // Rows are rounded cards (see X3Pro.PreferenceTheme); give them the
            // checklist's 24dp page margins and drop the default dividers.
            setDivider(null)
            val d = resources.displayMetrics.density
            listView.setPadding((24 * d).toInt(), (24 * d).toInt(), (24 * d).toInt(), (16 * d).toInt())
            listView.clipToPadding = false
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(app.x3pro.R.xml.root_preferences, rootKey)
            findPreference<Preference>("advanced_group")?.isVisible = isAdvancedUnlocked(requireContext())
            updateDpiSummary()

            findPreference<androidx.preference.ListPreference>(app.x3pro.i18n.AppLanguage.PREF_KEY)?.apply {
                value = app.x3pro.i18n.AppLanguage.current(requireContext())
                setOnPreferenceChangeListener { _, newValue ->
                    app.x3pro.i18n.AppLanguage.set(requireActivity(), newValue as String)
                    true
                }
            }

            // Tools that used to live on the home screen.
            findPreference<Preference>("tool_car_preview")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), app.x3pro.video.CarPreviewActivity::class.java))
                true
            }
            findPreference<Preference>("tool_setup")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), app.x3pro.onboarding.OnboardingActivity::class.java))
                true
            }
            findPreference<androidx.preference.EditTextPreference>("car_header_title")?.apply {
                val cur = AppSettings.carHeaderTitle(requireContext())
                summary = if (cur.isNotEmpty()) cur else getString(R.string.set_car_header_summary)
                setOnPreferenceChangeListener { _, newValue ->
                    val v = (newValue as? String)?.trim() ?: ""
                    summary = if (v.isNotEmpty()) v else getString(R.string.set_car_header_summary)
                    CarHomePresentation.notifyBackgroundChanged()
                    true
                }
            }
            findPreference<Preference>("tool_diagnostics")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), app.x3pro.diagnostics.ConnectionDiagnosticsActivity::class.java))
                true
            }

            findPreference<Preference>("accessibility_service_shortcut")?.setOnPreferenceClickListener {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                startActivity(intent)
                true
            }

            refreshIconThemeEntries()
            findPreference<Preference>("browse_online_themes")?.setOnPreferenceClickListener {
                showOnlineThemesDialog()
                true
            }
            findPreference<Preference>("import_theme_pack")?.setOnPreferenceClickListener {
                pickThemePack.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
                true
            }
            findPreference<Preference>("delete_custom_theme")?.setOnPreferenceClickListener {
                showDeleteCustomThemeDialog()
                true
            }
            findPreference<Preference>("car_background")?.setOnPreferenceClickListener {
                val ctx = requireContext()
                val items = AppSettings.listWallpapers(ctx)
                val activeId = AppSettings.activeWallpaper(ctx)
                val labels = arrayOf("+ إضافة صورة جديدة من المعرض") + items.map {
                    if (it.id == activeId) "✓ ${it.label}" else it.label
                }.toTypedArray()
                androidx.appcompat.app.AlertDialog.Builder(ctx)
                    .setTitle(R.string.set_background_title)
                    .setItems(labels) { _, which ->
                        if (which == 0) {
                            pickBackground.launch(arrayOf("image/*"))
                        } else {
                            val chosen = items[which - 1]
                            AppSettings.setActiveWallpaper(ctx, chosen.id)
                            CarHomePresentation.notifyBackgroundChanged()
                            updateBackgroundSummary()
                        }
                    }
                    .show()
                true
            }
            findPreference<Preference>("obd_device")?.apply {
                summary = AppSettings.obdName(requireContext()) ?: getString(app.x3pro.R.string.set_obd_device_none)
                setOnPreferenceClickListener {
                    showObdPickerDialog(this)
                    true
                }
            }
            findPreference<Preference>("gemini_api_key")?.apply {
                val cur = AppSettings.geminiApiKey(requireContext())
                summary = if (cur.isNotEmpty()) "••••••••" + cur.takeLast(4) else getString(app.x3pro.R.string.set_gemini_key_none)
                setOnPreferenceClickListener {
                    showGeminiKeyDialog(this)
                    true
                }
            }
            findPreference<Preference>("car_bt_device")?.apply {
                summary = AppSettings.carBluetoothName(requireContext()) ?: getString(app.x3pro.R.string.set_car_bt_none)
                setOnPreferenceClickListener {
                    showCarBtPickerDialog(this)
                    true
                }
            }
            findPreference<Preference>("tire_psi")?.apply {
                summary = AppSettings.tirePsi(requireContext())
                setOnPreferenceClickListener {
                    showTireDialog(this)
                    true
                }
            }
            findPreference<Preference>("reset_card_positions")?.setOnPreferenceClickListener {
                val p = androidx.preference.PreferenceManager.getDefaultSharedPreferences(requireContext())
                val ed = p.edit()
                p.all.keys.filter { it.startsWith("drag_") }.forEach { ed.remove(it) }
                ed.apply()
                android.widget.Toast.makeText(requireContext(), app.x3pro.R.string.set_reset_cards_done, android.widget.Toast.LENGTH_SHORT).show()
                true
            }
            findPreference<Preference>("car_background_reset")?.setOnPreferenceClickListener {
                val ctx = requireContext()
                val activeId = AppSettings.activeWallpaper(ctx)
                if (!activeId.startsWith("asset:") && activeId != AppSettings.WALLPAPER_NONE) {
                    AppSettings.deleteCustomWallpaper(ctx, activeId)
                } else {
                    AppSettings.setActiveWallpaper(ctx, AppSettings.WALLPAPER_NONE)
                }
                CarHomePresentation.notifyBackgroundChanged()
                updateBackgroundSummary()
                true
            }
            findPreference<Preference>("developer_tools")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), app.x3pro.diagnostics.DeveloperToolsActivity::class.java))
                true
            }
            findPreference<Preference>("notification_access")?.setOnPreferenceClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                true
            }
            findPreference<Preference>("car_profiles")?.setOnPreferenceClickListener {
                showCarProfilesDialog()
                true
            }
            findPreference<Preference>("prayer_location")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), PrayerLocationActivity::class.java))
                true
            }
            findPreference<androidx.preference.ListPreference>("prayer_method")?.apply {
                entries = app.x3pro.prayer.PrayerMethods.entryLabels(requireContext())
                entryValues = app.x3pro.prayer.PrayerMethods.entryValues
                if (value == null) value = "mwl"
            }
            findPreference<Preference>("youtube_sign_in")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), YouTubeAccountActivity::class.java))
                true
            }
            findPreference<Preference>("youtube_sign_out")?.setOnPreferenceClickListener {
                YouTubeAccountActivity.signOut {
                    if (!isAdded) return@signOut
                    Toast.makeText(requireContext(), R.string.set_toast_youtube_signed_out, Toast.LENGTH_SHORT).show()
                    updateYouTubeSummary()
                }
                true
            }
            findPreference<Preference>("check_for_updates_now")?.setOnPreferenceClickListener {
                app.x3pro.update.UpdateChecker.checkNow(requireContext(), manual = true)
                true
            }
            findPreference<Preference>("about_app_license")?.apply {
                summary = getString(R.string.set_about_summary_version, app.x3pro.BuildConfig.VERSION_NAME)
                setOnPreferenceClickListener {
                    showAboutLicenseDialog()
                    true
                }
            }
            findPreference<Preference>("about_source_repo")?.setOnPreferenceClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/karimmez1240/L-x3pro")))
                true
            }
            updateBackgroundSummary()
        }


        private fun showAboutLicenseDialog() {
            val ctx = requireContext()
            val msg = getString(
                R.string.set_about_dialog_body,
                app.x3pro.BuildConfig.VERSION_NAME,
            )
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle(R.string.set_about_title)
                .setMessage(msg)
                .setPositiveButton(R.string.set_about_open_source) { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/karimmez1240/L-x3pro")))
                }
                .setNegativeButton(R.string.set_close, null)
                .show()
        }

        private fun showCarProfilesDialog() {
            val context = requireContext()
            val profiles = CarProfiles.listProfiles(context)
            val items = (profiles + getString(R.string.set_profiles_save_current)).toTypedArray()
            android.app.AlertDialog.Builder(context)
                .setTitle(R.string.set_car_profiles_title)
                .setItems(items) { _, index ->
                    if (index == profiles.size) {
                        promptSaveProfile()
                    } else {
                        showProfileActionsDialog(profiles[index])
                    }
                }
                .setNegativeButton(R.string.set_close, null)
                .show()
        }

        private fun promptSaveProfile() {
            val context = requireContext()
            val input = android.widget.EditText(context).apply { setHint(R.string.set_profiles_name_hint) }
            android.app.AlertDialog.Builder(context)
                .setTitle(R.string.set_profiles_save_title)
                .setView(input)
                .setPositiveButton(R.string.set_save) { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isNotEmpty()) {
                        CarProfiles.saveProfile(context, name)
                        Toast.makeText(context, context.getString(R.string.set_profile_saved, name), Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(R.string.set_cancel, null)
                .show()
        }

        private fun showProfileActionsDialog(name: String) {
            val context = requireContext()
            android.app.AlertDialog.Builder(context)
                .setTitle(name)
                .setItems(arrayOf(getString(R.string.set_profile_load), getString(R.string.set_profile_delete))) { _, which ->
                    if (which == 0) {
                        CarProfiles.loadProfile(context, name)
                        Toast.makeText(context, context.getString(R.string.set_profile_loaded, name), Toast.LENGTH_SHORT).show()
                    } else {
                        CarProfiles.deleteProfile(context, name)
                        Toast.makeText(context, context.getString(R.string.set_profile_deleted, name), Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(R.string.set_cancel, null)
                .show()
        }

        private fun updatePrayerSummary() {
            val city = app.x3pro.prayer.PrayerPrefs.city(requireContext())
            findPreference<Preference>("prayer_location")?.summary =
                if (city != null) getString(R.string.set_prayer_location_summary_city, city.name, city.country)
                else getString(R.string.set_prayer_location_summary_none)
            findPreference<androidx.preference.ListPreference>("prayer_method")?.summary =
                app.x3pro.prayer.PrayerMethods.label(requireContext(), app.x3pro.prayer.PrayerPrefs.method(requireContext()))
        }

        private fun updateYouTubeSummary() {
            val signedIn = YouTubeAccountActivity.isSignedIn()
            findPreference<Preference>("youtube_sign_in")?.apply {
                title = getString(if (signedIn) R.string.set_youtube_signed_in_title else R.string.set_youtube_sign_in_title)
                summary = getString(if (signedIn) R.string.set_youtube_signed_in_summary
                    else R.string.set_youtube_sign_in_summary)
            }
            findPreference<Preference>("youtube_sign_out")?.isVisible = signedIn

        }

        private fun updateBackgroundSummary() {
            val ctx = requireContext()
            val activeId = AppSettings.activeWallpaper(ctx)
            val set = activeId != AppSettings.WALLPAPER_NONE
            val activeLabel = AppSettings.listWallpapers(ctx).firstOrNull { it.id == activeId }?.label
            findPreference<Preference>("car_background")?.summary =
                if (set && activeLabel != null) activeLabel else getString(R.string.set_background_summary)
            findPreference<Preference>("car_background_reset")?.isVisible = set
        }

        /**
         * Shows the actual computed density value so the owner can see what's
         * really being sent while calibrating manually -- empirically (not
         * the simple dp=px*density/160 model originally assumed), a HIGHER
         * declared density makes AA's UI look SMALLER on a real car screen,
         * confirmed from live testing. No confirmed correct target value
         * yet, so this doesn't change the formula, just makes the current
         * number visible instead of hidden.
         */

        @android.annotation.SuppressLint("MissingPermission")
        private fun showObdPickerDialog(pref: Preference) {
            val ctx = requireContext()
            if (android.os.Build.VERSION.SDK_INT >= 31 &&
                ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                val perm = android.Manifest.permission.BLUETOOTH_CONNECT
                if (shouldShowRequestPermissionRationale(perm)) {
                    androidx.appcompat.app.AlertDialog.Builder(ctx)
                        .setTitle("إذن البلوتوث")
                        .setMessage("يحتاج التطبيق إلى إذن البلوتوث لعرض الأجهزة المقترنة واختيار محول OBD-II.")
                        .setPositiveButton(android.R.string.ok) { _, _ -> requestPermissions(arrayOf(perm), 44) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    requestPermissions(arrayOf(perm), 44)
                }
                return
            }
            val adapter = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
            val bonded = adapter?.bondedDevices?.toList().orEmpty()
            val names = (listOf(getString(app.x3pro.R.string.set_obd_device_none)) + bonded.map { "${it.name ?: "BT"} (${it.address})" }).toTypedArray()
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle(app.x3pro.R.string.set_obd_device_title)
                .setItems(names) { _, which ->
                    if (which == 0) {
                        AppSettings.setObdDevice(ctx, null, null)
                        pref.summary = getString(app.x3pro.R.string.set_obd_device_none)
                    } else {
                        val dev = bonded[which - 1]
                        AppSettings.setObdDevice(ctx, dev.name ?: dev.address, dev.address)
                        pref.summary = dev.name ?: dev.address
                    }
                }
                .show()
        }

        @android.annotation.SuppressLint("MissingPermission")
        private fun showCarBtPickerDialog(pref: Preference) {
            val ctx = requireContext()
            if (android.os.Build.VERSION.SDK_INT >= 31 &&
                ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                val perm = android.Manifest.permission.BLUETOOTH_CONNECT
                if (shouldShowRequestPermissionRationale(perm)) {
                    androidx.appcompat.app.AlertDialog.Builder(ctx)
                        .setTitle("إذن البلوتوث")
                        .setMessage("يحتاج التطبيق إلى إذن البلوتوث لعرض الأجهزة المقترنة واختيار بلوتوث السيارة.")
                        .setPositiveButton(android.R.string.ok) { _, _ -> requestPermissions(arrayOf(perm), 45) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    requestPermissions(arrayOf(perm), 45)
                }
                return
            }
            val adapter = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
            val bonded = adapter?.bondedDevices?.toList().orEmpty()
            val names = (listOf(getString(app.x3pro.R.string.set_car_bt_none)) + bonded.map { "${it.name ?: "BT"} (${it.address})" }).toTypedArray()
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle(app.x3pro.R.string.set_car_bt_title)
                .setItems(names) { _, which ->
                    if (which == 0) {
                        AppSettings.setCarBluetoothDevice(ctx, null, null)
                        pref.summary = getString(app.x3pro.R.string.set_car_bt_none)
                    } else {
                        val dev = bonded[which - 1]
                        AppSettings.setCarBluetoothDevice(ctx, dev.name ?: dev.address, dev.address)
                        pref.summary = dev.name ?: dev.address
                    }
                }
                .show()
        }

        @Deprecated("Deprecated in Java")
        override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
            if ((requestCode == 44 || requestCode == 45) && grantResults.isNotEmpty() &&
                grantResults[0] != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !shouldShowRequestPermissionRationale(android.Manifest.permission.BLUETOOTH_CONNECT)
            ) {
                val ctx = context ?: return
                androidx.appcompat.app.AlertDialog.Builder(ctx)
                    .setTitle("إذن البلوتوث مطلوب")
                    .setMessage("تم رفض إذن البلوتوث بشكل دائم. يمكنك تفعيله من إعدادات التطبيق.")
                    .setPositiveButton("فتح الإعدادات") { _, _ ->
                        startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}"),
                            )
                        )
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        private fun showGeminiKeyDialog(pref: Preference) {
            val ctx = requireContext()
            val input = android.widget.EditText(ctx).apply {
                hint = "AIza..."
                setText(AppSettings.geminiApiKey(ctx))
            }
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle(app.x3pro.R.string.set_gemini_key_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val k = input.text.toString().trim()
                    AppSettings.setGeminiApiKey(ctx, k)
                    pref.summary = if (k.isNotEmpty()) "••••••••" + k.takeLast(4) else getString(app.x3pro.R.string.set_gemini_key_none)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        private fun showTireDialog(pref: Preference) {
            val ctx = requireContext()
            val input = android.widget.EditText(ctx).apply {
                setText(AppSettings.tirePsi(ctx))
            }
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle(app.x3pro.R.string.set_tire_psi_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val v = input.text.toString().trim().ifEmpty { "2.3 / 2.3 · 2.3 / 2.3 BAR" }
                    AppSettings.setTirePsi(ctx, v)
                    pref.summary = v
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        private fun refreshIconThemeEntries() {
            val ctx = context ?: return
            val lp = findPreference<androidx.preference.ListPreference>("icon_theme") ?: return
            val baseEntries = resources.getStringArray(R.array.icon_theme_entries).toMutableList()
            val baseValues = resources.getStringArray(R.array.icon_theme_values).toMutableList()
            val customPacks = ThemePackManager.listCustomPacks(ctx)
            customPacks.forEach { pack ->
                baseEntries.add(pack.name)
                baseValues.add("pack:${pack.id}")
            }
            lp.entries = baseEntries.toTypedArray()
            lp.entryValues = baseValues.toTypedArray()
            lp.value = AppSettings.iconTheme(ctx)
            findPreference<Preference>("delete_custom_theme")?.isVisible = customPacks.isNotEmpty()
        }

        private fun showOnlineThemesDialog() {
            val act = activity ?: return
            val ctx = act.applicationContext
            Toast.makeText(ctx, "جارٍ جلب قائمة الحزم من الموقع...", Toast.LENGTH_SHORT).show()
            Thread {
                val result = runCatching { ThemePackManager.fetchOnlineCatalog() }
                act.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    val packs = result.getOrNull()
                    if (packs == null) {
                        Toast.makeText(ctx, "تعذر الاتصال بالموقع: ${result.exceptionOrNull()?.message ?: ""}", Toast.LENGTH_LONG).show()
                        return@runOnUiThread
                    }
                    if (packs.isEmpty()) {
                        Toast.makeText(ctx, "لا توجد حزم متاحة حالياً.", Toast.LENGTH_SHORT).show()
                        return@runOnUiThread
                    }
                    val labels = packs.map { "${it.name} — ${it.subtitle} (${it.sizeKb} KB)" }.toTypedArray()
                    androidx.appcompat.app.AlertDialog.Builder(act)
                        .setTitle("حزم الثيمات والخلفيات")
                        .setItems(labels) { _, which ->
                            val chosen = packs[which]
                            Toast.makeText(ctx, "جارٍ تحميل ${chosen.name}...", Toast.LENGTH_SHORT).show()
                            Thread {
                                val res = ThemePackManager.downloadAndInstall(ctx, chosen.downloadUrl, chosen.sha256)
                                if (res.ok) CarHomePresentation.notifyBackgroundChanged()
                                act.runOnUiThread {
                                    if (!isAdded) return@runOnUiThread
                                    if (res.ok) {
                                        Toast.makeText(ctx, "تم تثبيت ${chosen.name} بنجاح", Toast.LENGTH_LONG).show()
                                        refreshIconThemeEntries()
                                        updateBackgroundSummary()
                                    } else {
                                        Toast.makeText(ctx, "فشل التحميل: ${res.error}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }.start()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }.start()
        }

        private fun showDeleteCustomThemeDialog() {
            val act = activity ?: return
            val ctx = act.applicationContext
            val packs = ThemePackManager.listCustomPacks(ctx)
            if (packs.isEmpty()) return
            val labels = packs.map { "${it.name} (${it.iconCount} أيقونات)" }.toTypedArray()
            androidx.appcompat.app.AlertDialog.Builder(act)
                .setTitle("حذف حزمة أيقونات")
                .setItems(labels) { _, which ->
                    val chosen = packs[which]
                    ThemePackManager.deletePack(ctx, "pack:${chosen.id}")
                    CarHomePresentation.notifyBackgroundChanged()
                    refreshIconThemeEntries()
                    Toast.makeText(ctx, "تم حذف ${chosen.name}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        private fun updateDpiSummary() {
            val context = requireContext()
            val density = AppSettings.manualVideoDpi(context)
            findPreference<androidx.preference.SwitchPreferenceCompat>("video_dpi_auto")?.summary =
                getString(R.string.set_dpi_auto_summary_current, density)
            findPreference<Preference>("video_dpi_manual")?.summary =
                getString(R.string.set_dpi_manual_summary_current, density)
        }
    }
}
