package com.techdevourer.anycraft.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.techdevourer.anycraft.BuildConfig
import com.techdevourer.anycraft.map.TileSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed interface UpdateState {
    data object NotChecked : UpdateState
    data object Checking : UpdateState
    data object CheckFailed : UpdateState
    data object UpToDate : UpdateState

    /** There is a newer version; [problem] says why installing it did not work the last time. */
    data class Available(val release: Release, val problem: String? = null) : UpdateState
    data class Downloading(val release: Release, val percent: Int) : UpdateState

    /** Android is asking the user to confirm. */
    data class Confirming(val release: Release) : UpdateState
}

/**
 * Looks for a newer release and installs it when the user presses UPDATE. The download has to match the
 * checksum in version.json, and Android itself refuses an APK that is not signed with this app's key.
 */
class Updater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val address: String = BuildConfig.UPDATE_URL,
    private val installed: Int = BuildConfig.VERSION_CODE,
) {
    private val saved = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.NotChecked)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val _map = MutableStateFlow(TileSource.BUILT_IN)
    val map: StateFlow<TileSource> = _map.asStateFlow()

    private val installerAnswers = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onInstallerAnswer(intent)
    }

    init {
        ContextCompat.registerReceiver(
            context, installerAnswers, IntentFilter(ACTION_INSTALL), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        saved.getString("release", null)?.let(Release::parse)?.let(::show)
    }

    fun close() = context.unregisterReceiver(installerAnswers)

    /** Checks by itself, but not more often than twice a day. */
    fun checkSometimes() {
        val age = System.currentTimeMillis() - saved.getLong("checkedAt", 0)
        if (age !in 0..CHECK_EVERY_MS) check()
    }

    fun check() {
        val before = _state.value
        if (before is UpdateState.Checking || before is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        scope.launch(Dispatchers.IO) {
            val text = runCatching { open(address).use { it.readBytes().decodeToString() } }.getOrNull()
            val release = text?.let(Release::parse)
            if (release == null) {
                _state.value = before as? UpdateState.Available ?: UpdateState.CheckFailed
                return@launch
            }
            saved.edit().putString("release", text).putLong("checkedAt", System.currentTimeMillis()).apply()
            show(release)
        }
    }

    private fun show(release: Release) {
        _map.value = release.map ?: TileSource.BUILT_IN
        _state.value = if (release.number > installed) UpdateState.Available(release) else UpdateState.UpToDate
    }

    fun install(release: Release) {
        if (_state.value !is UpdateState.Available) return
        _state.value = UpdateState.Downloading(release, 0)
        scope.launch(Dispatchers.IO) {
            try {
                downloadAndInstall(release)
            } catch (e: IOException) {
                _state.value = UpdateState.Available(release, "The download stopped. Check the internet connection and try again.")
            } catch (e: RuntimeException) {
                _state.value = UpdateState.Available(release, "Android did not accept the update: ${e.message}")
            }
        }
    }

    private fun downloadAndInstall(release: Release) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { old -> runCatching { installer.abandonSession(old.sessionId) } }
        val id = installer.createSession(
            SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(release.size)
            },
        )
        installer.openSession(id).use { session ->
            val checksum = session.openWrite("AnyCraft.apk", 0, release.size).use { file ->
                download(release, file).also { session.fsync(file) }
            }
            if (checksum != release.sha256) {
                session.abandon()
                _state.value = UpdateState.Available(release, "The download was damaged, so it was not installed. Try again.")
                return
            }
            _state.value = UpdateState.Confirming(release)
            session.commit(answerTo(id))
        }
    }

    /** Copies the APK into [file] and returns its SHA-256. */
    private fun download(release: Release, file: OutputStream): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var done = 0L
        open(release.apk).use { from ->
            while (true) {
                val count = from.read(buffer)
                if (count < 0) break
                done += count
                if (done > release.size) break // not the file that was announced; the checksum will say so
                sha.update(buffer, 0, count)
                file.write(buffer, 0, count)
                _state.value = UpdateState.Downloading(release, (done * 100 / release.size).toInt())
            }
        }
        if (done < release.size) throw IOException("only $done of ${release.size} bytes")
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    private fun open(address: String): InputStream {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.useCaches = false
        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IOException("HTTP ${connection.responseCode}")
        }
        return connection.inputStream
    }

    private fun answerTo(session: Int) = PendingIntent.getBroadcast(
        context, session, Intent(ACTION_INSTALL).setPackage(context.packageName),
        // Android fills in the answer, so this intent has to be changeable.
        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
    ).intentSender

    private var question: Intent? = null

    /** Android's question can be missed, for example when the screen was off. */
    fun askAgain() {
        question?.let(context::startActivity)
    }

    private fun onInstallerAnswer(intent: Intent) {
        val release = (_state.value as? UpdateState.Confirming)?.release ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                askAgain()
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android closes the old version of the app now
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = UpdateState.Available(release)
            PackageInstaller.STATUS_FAILURE_CONFLICT -> _state.value =
                UpdateState.Available(release, "This update is not signed with the same key as this app, so Android refused it.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> _state.value =
                UpdateState.Available(release, "There is not enough free space on this phone.")
            else -> _state.value = UpdateState.Available(
                release, "Android did not install it: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}",
            )
        }
    }

    private companion object {
        const val ACTION_INSTALL = "com.techdevourer.anycraft.INSTALL"
        const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L
    }
}
