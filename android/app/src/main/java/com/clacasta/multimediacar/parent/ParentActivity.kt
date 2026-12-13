package com.clacasta.multimediacar.parent

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.clacasta.multimediacar.BuildConfig
import com.clacasta.multimediacar.R
import com.clacasta.multimediacar.admin.UnlockState
import com.clacasta.multimediacar.data.Catalog
import com.clacasta.multimediacar.databinding.ActivityParentBinding
import com.clacasta.multimediacar.sync.SyncWorker

/** Menú de padres protegido con PIN: sincronizar ahora, ver espacio y salir del modo bloqueo. */
class ParentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityParentBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityParentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        askPin()
    }

    private fun askPin() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("PIN de padres")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Entrar") { _, _ ->
                if (input.text.toString() == BuildConfig.PARENT_PIN) showMenu() else finish()
            }
            .setNegativeButton("Cancelar") { _, _ -> finish() }
            .show()
    }

    private fun showMenu() {
        val items = Catalog.localItems(this)
        val gb = items.sumOf { it.size } / 1e9
        binding.info.text = "%d vídeos · %.2f GB".format(items.size, gb)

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
        binding.close.setOnClickListener { finish() }
        showLockStatus()
    }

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
