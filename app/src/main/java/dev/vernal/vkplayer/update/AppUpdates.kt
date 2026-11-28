package dev.vernal.vkplayer.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import dev.vernal.vkplayer.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal sealed interface UpdateState {
	data object Idle : UpdateState
	data object Checking : UpdateState
	data class Status(val message: String, val error: Boolean = false) : UpdateState
	data class Downloading(val show: Boolean) : UpdateState
	data class Offer(
		val release: GitHubRelease,
		val show: Boolean,
		val apk: File? = null,
		val message: String? = null,
	) : UpdateState
}

internal class AppUpdates(
	private val context: Context,
	private val scope: CoroutineScope,
	private val source: GitHubReleases = GitHubReleases(),
) {
	private val preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
	private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
	val state = mutableState.asStateFlow()

	fun check(manual: Boolean = false) {
		val previous = mutableState.value
		if (previous is UpdateState.Checking || previous is UpdateState.Downloading) return
		val now = System.currentTimeMillis()
		if (!manual && now - preferences.getLong("last_check", 0) in 0 until 3_600_000L) return
		preferences.edit { putLong("last_check", now) }
		mutableState.value = UpdateState.Checking
		scope.launch {
			try {
				mutableState.value = withContext(Dispatchers.IO) {
					val latest = source.latest()
					val update = latest?.let { newerRelease(it, BuildConfig.VERSION_NAME) }
					when {
						update != null -> UpdateState.Offer(
							release = update,
							show = manual || update.version != preferences.getString("dismissed_version", null),
							apk = (previous as? UpdateState.Offer)?.takeIf { it.release == update }?.apk?.takeIf { it.isFile },
						)
						!manual -> UpdateState.Idle
						latest == null -> UpdateState.Status("На GitHub пока нет опубликованных обновлений.")
						else -> UpdateState.Status("Установлена последняя версия.")
					}
				}
			} catch (error: IOException) {
				mutableState.value = if (manual) UpdateState.Status(
					(error as? UpdateException)?.message ?: "Не удалось проверить обновления. Проверьте подключение к интернету.",
					error = true,
				) else previous
			}
		}
	}

	fun dismiss() {
		when (val current = mutableState.value) {
			is UpdateState.Offer -> {
				preferences.edit { putString("dismissed_version", current.release.version) }
				mutableState.value = current.copy(show = false)
			}
			is UpdateState.Downloading -> mutableState.value = current.copy(show = false)
			else -> Unit
		}
	}

	fun download() {
		val offer = mutableState.value as? UpdateState.Offer ?: return
		mutableState.value = UpdateState.Downloading(show = true)
		scope.launch {
			val ready = try {
				val apk = withContext(Dispatchers.IO) { prepareApk(offer.release) }
				offer.copy(apk = apk, message = null)
			} catch (error: IOException) {
				offer.copy(apk = null, message = (error as? UpdateException)?.message
					?: "Не удалось скачать обновление. Проверьте подключение и свободное место.")
			}
			mutableState.value = ready.copy(show = (mutableState.value as UpdateState.Downloading).show)
		}
	}

	fun install(from: Context) {
		val offer = mutableState.value as? UpdateState.Offer ?: return
		val file = offer.apk
		if (file == null || !file.isFile) {
			mutableState.value = offer.copy(apk = null, message = "Скачанный APK удалён из кеша. Скачайте обновление ещё раз.")
			return
		}
		try {
			if (!context.packageManager.canRequestPackageInstalls()) {
				from.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null)))
				mutableState.value = offer.copy(message = "Разрешите установку из этого источника, вернитесь и нажмите «Установить».")
				return
			}
			val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
			from.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(apkUri, "application/vnd.android.package-archive")
				.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
			dismiss()
		} catch (_: ActivityNotFoundException) {
			mutableState.value = offer.copy(message = "Android не смог открыть установщик приложений.")
		} catch (_: SecurityException) {
			mutableState.value = offer.copy(message = "Android запретил открытие установщика приложений.")
		}
	}

	private fun prepareApk(release: GitHubRelease): File {
		val directory = File(context.cacheDir, "updates")
		if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create APK cache")
		val partial = File(directory, "update-partial.apk")
		val apk = File(directory, "VK-Player-${release.version}.apk")
		try {
			source.download(release, partial)
			verifyApk(partial, release)
			if (!partial.renameTo(apk)) throw IOException("Could not store the verified APK")
			return apk
		} finally {
			partial.delete()
		}
	}

	@Suppress("DEPRECATION") // GET_SIGNATURES is required on Android 8.
	private fun verifyApk(file: File, release: GitHubRelease) {
		val manager = context.packageManager
		val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
		val installed = manager.getPackageInfo(context.packageName, flags)
		val archive = manager.getPackageArchiveInfo(file.path, flags)
		if (archive == null || archive.packageName != context.packageName || archive.versionName != release.version ||
			PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
			throw UpdateException("APK не подходит для обновления установленной версии.")
		}
		val installedSigners = installed.signers()
		if (installedSigners.isEmpty() || archive.signers() != installedSigners) {
			throw UpdateException("Подпись APK отличается от подписи установленного приложения.")
		}
	}

	@Suppress("DEPRECATION")
	private fun PackageInfo.signers(): Set<Signature> =
		(if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures).orEmpty().toSet()
}
