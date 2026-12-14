package com.clacasta.multimediacar.parent

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.clacasta.multimediacar.App
import com.clacasta.multimediacar.R
import com.clacasta.multimediacar.admin.Kiosk
import com.clacasta.multimediacar.admin.UnlockState
import com.clacasta.multimediacar.data.Catalog
import com.clacasta.multimediacar.data.ParentPrefs
import com.clacasta.multimediacar.data.ProfileState
import com.clacasta.multimediacar.data.Profiles
import com.clacasta.multimediacar.databinding.ActivityParentBinding
import com.clacasta.multimediacar.sync.SyncStatus
import com.clacasta.multimediacar.usage.UsageBudget
import com.clacasta.multimediacar.usage.UsageTimer
import com.clacasta.multimediacar.sync.SyncWorker
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Menú de padres protegido con PIN: sincronizar ahora, ver espacio y salir del modo bloqueo. */
class ParentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityParentBinding
    private lateinit var pin: ParentPrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityParentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.visibility = View.INVISIBLE // nada del menú a la vista hasta acertar el PIN
        pin = ParentPrefs.from(this)
        askPin()
    }

    private fun askPin() {
        val wait = pin.lockoutRemainingMs()
        if (wait > 0) {
            toast(getString(R.string.pin_locked_out, seconds(wait))); finish(); return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("PIN de padres")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Entrar") { _, _ ->
                when (val r = pin.check(input.text.toString())) {
                    ParentPrefs.Result.Ok -> showMenu()
                    is ParentPrefs.Result.Wrong -> {
                        toast(getString(R.string.pin_wrong, r.attemptsLeft)); finish()
                    }
                    is ParentPrefs.Result.LockedOut -> {
                        toast(getString(R.string.pin_locked_out, seconds(r.waitMs))); finish()
                    }
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> finish() }
            .show()
    }

    private fun showMenu() {
        binding.root.visibility = View.VISIBLE
        val items = Catalog.localItems(this)
        val gb = items.sumOf { it.size } / 1e9
        val videos = if (items.size == 1) "1 vídeo" else "${items.size} vídeos"
        binding.info.text = "%s · %.1f GB".format(Locale("es", "ES"), videos, gb)
        showSyncStatus()
        // Se actualiza solo al acabar una sincronización con el menú abierto
        SyncStatus.prefs(this).registerOnSharedPreferenceChangeListener(syncListener)

        binding.syncNow.setOnClickListener {
            WorkManager.getInstance(this).enqueue(OneTimeWorkRequestBuilder<SyncWorker>().build())
            Toast.makeText(this, "Sincronizando…", Toast.LENGTH_SHORT).show()
        }
        binding.unlock.setOnClickListener {
            UnlockState.unlock(this)
            runCatching { stopLockTask() }
            Toast.makeText(this, getString(R.string.unlocked_toast, minutes(UnlockState.DURATION_MS)), Toast.LENGTH_SHORT).show()
            showLockStatus()
        }
        binding.relock.setOnClickListener {
            UnlockState.relock(this)
            finish() // el launcher vuelve a bloquear en onResume
        }
        binding.openSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
        binding.changePin.setOnClickListener { askNewPin() }
        binding.setUsage.setOnClickListener { askUsageLimit() }
        showProfile()
        showUsage()
        binding.removeOwner.visibility = if (Kiosk.isDeviceOwner(this)) View.VISIBLE else View.GONE
        binding.removeOwner.setOnClickListener { confirmRemoveOwner() }
        binding.close.setOnClickListener { finish() }
        showLockStatus()
    }

    private val syncListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread { showSyncStatus() }
    }

    override fun onDestroy() {
        SyncStatus.prefs(this).unregisterOnSharedPreferenceChangeListener(syncListener)
        super.onDestroy()
    }

    private fun showSyncStatus() {
        val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        binding.syncStatus.text = SyncStatus.describe(SyncStatus.load(this)) { format.format(Date(it)) }
        binding.freeSpace.text = SyncStatus.describeFreeSpace(Catalog.mediaDir(this).usableSpace)
    }

    // Si el tiempo se acaba con el menú abierto, no se salta al launcher: solo se actualiza
    private val onTimeUp: () -> Unit = { if (binding.root.visibility == View.VISIBLE) showUsage() }

    override fun onStart() {
        super.onStart()
        (application as App).usage.addListener(onTimeUp)
    }

    override fun onStop() {
        (application as App).usage.removeListener(onTimeUp)
        super.onStop()
    }

    /** Perfil elegido y botón para cambiarlo; solo con 2 o más perfiles (T-069). */
    private fun showProfile() {
        val profiles = runCatching { Catalog.localProfiles(this) }.getOrDefault(emptyList())
        val current = Profiles.current(profiles, ProfileState.savedId(this))
        val show = profiles.size >= 2
        binding.profileStatus.visibility = if (show) View.VISIBLE else View.GONE
        binding.changeProfile.visibility = if (show) View.VISIBLE else View.GONE
        binding.profileStatus.text = getString(
            R.string.profile_current, profiles.firstOrNull { it.id == current }?.name ?: "—"
        )
        binding.changeProfile.setOnClickListener {
            // El launcher vuelve a mostrar el selector al no haber perfil elegido
            ProfileState.clear(this)
            finish()
        }
    }

    private fun showUsage() {
        binding.usageStatus.text = UsageBudget.describe(UsageTimer.load(this))
    }

    /** Fijar un límite empieza a contar de cero; también sirve para quitar el «se acabó». */
    private fun askUsageLimit() {
        val minutes = UsageBudget.CHOICES_MIN
        val labels = minutes.map { getString(R.string.usage_minutes, it) } + getString(R.string.usage_no_limit)
        AlertDialog.Builder(this)
            .setTitle(R.string.usage_set)
            .setItems(labels.toTypedArray()) { _, which ->
                val limitMs = minutes.getOrNull(which)?.let { it * 60_000L } ?: 0L
                UsageTimer.setLimit(this, limitMs)
                showUsage()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askNewPin() {
        fun pinField(hint: Int) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setHint(hint)
        }
        val first = pinField(R.string.pin_new)
        val second = pinField(R.string.pin_repeat)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(first); addView(second)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.change_pin)
            .setView(form)
            .setPositiveButton(R.string.save) { _, _ ->
                val a = first.text.toString()
                when {
                    !ParentPrefs.isValidPin(a) -> toast(getString(R.string.pin_invalid, ParentPrefs.MIN_LENGTH, ParentPrefs.MAX_LENGTH))
                    a != second.text.toString() -> toast(getString(R.string.pin_mismatch))
                    else -> { pin.setPin(a); toast(getString(R.string.pin_changed)) }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmRemoveOwner() {
        AlertDialog.Builder(this)
            .setTitle(R.string.remove_owner)
            .setMessage(R.string.remove_owner_message)
            .setPositiveButton(R.string.remove_owner_confirm) { _, _ ->
                if (Kiosk.removeDeviceOwner(this)) {
                    toast(getString(R.string.remove_owner_done))
                    binding.removeOwner.visibility = View.GONE
                    showLockStatus()
                } else {
                    toast(getString(R.string.remove_owner_failed))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun seconds(ms: Long) = ((ms + 999) / 1000).toInt()

    private fun showLockStatus() {
        val remaining = UnlockState.remainingMs(this)
        val unlocked = remaining > 0
        binding.lockStatus.text = if (unlocked) {
            getString(R.string.lock_status_unlocked, minutes(remaining))
        } else {
            getString(R.string.lock_status_locked)
        }
        binding.unlock.visibility = if (unlocked) View.GONE else View.VISIBLE
        binding.relock.visibility = if (unlocked) View.VISIBLE else View.GONE
        binding.openSettings.visibility = if (unlocked) View.VISIBLE else View.GONE
    }

    private fun minutes(ms: Long) = ((ms + 59_999) / 60_000).toInt()
}
