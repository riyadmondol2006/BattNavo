package com.riyadm.BattNavo.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.riyadm.BattNavo.App
import com.riyadm.BattNavo.BuildConfig
import com.riyadm.BattNavo.core.Versions
import com.riyadm.BattNavo.data.AppJson
import com.riyadm.BattNavo.monitor.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
private data class GhRelease(
    @SerialName("tag_name") val tag: String,
    val body: String? = null,
    @SerialName("html_url") val page: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GhAsset> = emptyList(),
)

@Serializable
private data class GhAsset(
    val name: String,
    val size: Long = 0,
    val digest: String? = null,
    @SerialName("browser_download_url") val url: String,
)

data class Release(val version: String, val notes: String, val page: String, val url: String, val size: Long, val sha256: String?)

enum class UpdateError { OFFLINE, NO_RELEASES, BAD_FILE, WRONG_SIGNATURE, INSTALL }

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data class NeedsPermission(val release: Release) : UpdateState
    data class Installing(val release: Release) : UpdateState
    /** Android wants the user to confirm; [intent] opens its dialog. */
    data class Confirm(val release: Release, val intent: Intent) : UpdateState
    data class Failed(val error: UpdateError, val release: Release?) : UpdateState
}

/** Finds new builds on GitHub Releases, verifies them and hands them to Android's installer. */
class Updater(private val app: App) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()

    suspend fun check(): Release? {
        _state.value = UpdateState.Checking
        return try {
            val r = fetch()
            app.settings.updateData { it.copy(lastUpdateCheck = System.currentTimeMillis()) }
            val newer = r != null && Versions.isNewer(r.version, BuildConfig.VERSION_NAME)
            _state.value = when {
                r == null -> UpdateState.Failed(UpdateError.NO_RELEASES, null)
                newer -> UpdateState.Available(r)
                else -> UpdateState.Current
            }
            r.takeIf { newer }
        } catch (e: IOException) {
            Log.w("Update check failed", e)
            _state.value = UpdateState.Failed(UpdateError.OFFLINE, null)
            null
        } catch (e: SerializationException) {
            Log.w("Update check returned something unexpected", e)
            _state.value = UpdateState.Failed(UpdateError.OFFLINE, null)
            null
        }
    }

    /** Null means there is no release. */
    private suspend fun fetch(): Release? = withContext(Dispatchers.IO) { fetch(BuildConfig.UPDATE_FILE) ?: fetch(BuildConfig.UPDATE_API) }

    private fun fetch(url: String): Release? {
        val c = open(url)
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val r = AppJson.decodeFromString(GhRelease.serializer(), c.inputStream.use { it.readBytes().decodeToString() })
            val apk = r.assets.firstOrNull { it.name.endsWith(".apk") }
            if (r.draft || r.prerelease || apk == null) return null
            if (!BuildConfig.DEBUG && !apk.url.startsWith("https://")) throw IOException("Refusing an insecure download")
            return Release(r.tag.removePrefix("v"), r.body.orEmpty().trim(), r.page, apk.url, apk.size, apk.digest?.removePrefix("sha256:"))
        } finally {
            c.disconnect()
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "BattNavo")
    }

    suspend fun install(release: Release) {
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(release)
            return
        }
        try {
            val file = download(release)
            verify(file, release)?.let { error ->
                file.delete()
                _state.value = UpdateState.Failed(error, release)
                return
            }
            _state.value = UpdateState.Installing(release)
            withContext(Dispatchers.IO) { commit(file) }
        } catch (e: StorageException) {
            Log.w("Could not store the update", e)
            _state.value = UpdateState.Failed(UpdateError.INSTALL, release)
        } catch (e: SecurityException) {
            Log.w("Installing apps is not allowed here", e)
            _state.value = UpdateState.Failed(UpdateError.INSTALL, release)
        } catch (e: IllegalStateException) {
            Log.w("The install session failed", e)
            _state.value = UpdateState.Failed(UpdateError.INSTALL, release)
        } catch (e: IOException) {
            Log.w("Update download failed", e)
            _state.value = UpdateState.Failed(UpdateError.OFFLINE, release)
        }
    }

    private suspend fun download(r: Release): File = withContext(Dispatchers.IO) {
        val dir = File(app.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "BattNavo-${r.version}.apk")
        _state.value = UpdateState.Downloading(r, 0f)
        val c = open(r.url)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: r.size
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = 0
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        try {
                            out.write(buf, 0, n)
                        } catch (e: IOException) {
                            throw StorageException(e)
                        }
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != shown) {
                            shown = pct
                            _state.value = UpdateState.Downloading(r, pct / 100f)
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        file
    }

    /** The checksum catches a broken download; the certificate check catches a build from anyone else. */
    private suspend fun verify(file: File, r: Release): UpdateError? = withContext(Dispatchers.IO) {
        if (r.sha256 != null) {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { s ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            if (md.digest().joinToString("") { "%02x".format(it) } != r.sha256.lowercase()) return@withContext UpdateError.BAD_FILE
        }
        val pm = app.packageManager
        val flag = signatureFlag()
        val next = pm.getPackageArchiveInfo(file.path, flag) ?: return@withContext UpdateError.BAD_FILE
        val mine = pm.getPackageInfo(app.packageName, flag)
        if (next.packageName != app.packageName) return@withContext UpdateError.BAD_FILE
        if (PackageInfoCompat.getLongVersionCode(next) <= PackageInfoCompat.getLongVersionCode(mine)) return@withContext UpdateError.BAD_FILE
        if (certificates(next).intersect(certificates(mine)).isEmpty()) UpdateError.WRONG_SIGNATURE else null
    }

    @Suppress("DEPRECATION")
    private fun signatureFlag() =
        // Android 9 and 10 read certificates from an APK file only when the old flag is set as well.
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun certificates(p: PackageInfo): Set<String> {
        val list = if (Build.VERSION.SDK_INT >= 28) {
            p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } ?: p.signatures
        } else p.signatures
        return list.orEmpty().map { it.toCharsString() }.toSet()
    }

    @SuppressLint("RequestInstallPackagesPolicy")
    private fun commit(file: File) {
        val installer = app.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val done = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java), flags)
            session.commit(done.intentSender)
        }
    }

    /** Opens Android's dialog if the app is visible, and leaves a way back to it if it is not. */
    internal fun onConfirmNeeded(intent: Intent) {
        val release = (_state.value as? UpdateState.Installing)?.release
        if (release != null) _state.value = UpdateState.Confirm(release, intent)
        if (app.monitor.watching) runCatching { app.startActivity(intent) } else if (release != null) app.notifications.showUpdate(release)
    }

    internal fun onInstallResult(status: Int, message: String?) {
        val release = when (val s = _state.value) {
            is UpdateState.Installing -> s.release
            is UpdateState.Confirm -> s.release
            else -> null
        }
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> _state.value = UpdateState.Current
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = release?.let { UpdateState.Available(it) } ?: UpdateState.Idle
            else -> {
                Log.w("Install failed: $status $message")
                _state.value = UpdateState.Failed(UpdateError.INSTALL, release)
            }
        }
    }

    companion object {
        fun permissionIntent(context: Context) =
            Intent(SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "update-check", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInitialDelay(1, TimeUnit.HOURS)
                    .build(),
            )
        }
    }
}

/** Disk trouble, kept apart from network trouble so the message can be right. */
private class StorageException(cause: IOException) : IOException(cause)

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val s = app.settings.data.first()
        if (!s.checkUpdates) return Result.success()
        val r = app.updater.check()
        if (r == null) return if (app.updater.state.value is UpdateState.Failed && runAttemptCount < 3) Result.retry() else Result.success()
        if (r.version != s.skippedVersion) app.notifications.showUpdate(r)
        return Result.success()
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
            (context.applicationContext as App).updater.onConfirmNeeded(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        (context.applicationContext as App).updater.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
