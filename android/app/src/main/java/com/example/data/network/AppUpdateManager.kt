package com.example.data.network

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val directApkUrl: String
)

sealed class UpdateCheckResult {
    data class Available(val info: AppUpdateInfo) : UpdateCheckResult()
    data class UpToDate(val info: AppUpdateInfo) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class ApkDownloadResult {
    data class Success(val apkFile: File) : ApkDownloadResult()
    data class Error(val message: String) : ApkDownloadResult()
}

class AppUpdateManager(
    private val versionUrl: String = UPDATE_VERSION_URL,
    baseClient: OkHttpClient? = null
) {
    private val metadataClient: OkHttpClient = (baseClient ?: OkHttpClient.Builder().build())
        .newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val downloadClient: OkHttpClient = (baseClient ?: OkHttpClient.Builder().build())
        .newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun checkForUpdates(currentVersionCode: Int): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            // Cache-buster: raw.githubusercontent serves version.json with
            // Cache-Control max-age=300, so a check right after an OTA push
            // can read the previous version and wrongly say "latest".
            val separator = if (versionUrl.contains('?')) "&" else "?"
            val request = Request.Builder()
                .url("$versionUrl${separator}t=${System.currentTimeMillis()}")
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .header("User-Agent", "MultiAgent-Android/${BuildConfig.VERSION_NAME}")
                .get()
                .build()

            metadataClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error(
                        "Unable to check for updates (HTTP ${response.code})."
                    )
                }
                val rawBody = response.body?.string().orEmpty()
                val parsed = parseVersionJson(rawBody)
                    ?: return@withContext UpdateCheckResult.Error(
                        "Invalid update info received from server."
                    )

                if (parsed.versionCode > currentVersionCode) {
                    UpdateCheckResult.Available(parsed)
                } else {
                    UpdateCheckResult.UpToDate(parsed)
                }
            }
        } catch (e: UnknownHostException) {
            UpdateCheckResult.Error("No internet connection. Check your network and try again.")
        } catch (e: ConnectException) {
            UpdateCheckResult.Error("No internet connection. Unable to reach update server.")
        } catch (e: NoRouteToHostException) {
            UpdateCheckResult.Error("No internet connection. Unable to reach update server.")
        } catch (e: SocketTimeoutException) {
            UpdateCheckResult.Error("Connection timed out while checking for updates.")
        } catch (e: SocketException) {
            UpdateCheckResult.Error("Network connection interrupted. Please try again.")
        } catch (e: IOException) {
            UpdateCheckResult.Error(
                "Network error while checking for updates: ${e.message ?: "please try again."}"
            )
        } catch (e: Exception) {
            UpdateCheckResult.Error(
                "Could not check for updates: ${e.message ?: "unexpected error."}"
            )
        }
    }

    suspend fun downloadApk(
        apkUrl: String,
        cacheDir: File,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): ApkDownloadResult = withContext(Dispatchers.IO) {
        if (!isAllowedDownloadUrl(apkUrl)) {
            return@withContext ApkDownloadResult.Error("Invalid APK download URL.")
        }

        val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
        // Clean previous partial or old APK files before downloading
        updatesDir.listFiles()?.forEach { it.delete() }

        val partFile = File(updatesDir, "multi-agent-update.apk.part")
        val finalFile = File(updatesDir, "multi-agent-update.apk")

        try {
            val request = Request.Builder()
                .url(apkUrl.trim())
                .header("User-Agent", "MultiAgent-Android/${BuildConfig.VERSION_NAME}")
                .get()
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext ApkDownloadResult.Error(
                        "Failed to download update (HTTP ${response.code})."
                    )
                }
                val body = response.body
                    ?: return@withContext ApkDownloadResult.Error("Empty APK response from server.")

                val totalBytes = body.contentLength()
                var bytesReadTotal = 0L
                var lastReportTime = 0L
                onProgress(0L, totalBytes)

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesReadTotal += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportTime >= 100L) {
                                lastReportTime = now
                                onProgress(bytesReadTotal, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                if (bytesReadTotal <= 0L || !partFile.exists()) {
                    partFile.delete()
                    return@withContext ApkDownloadResult.Error("Downloaded APK file was empty.")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                onProgress(bytesReadTotal, if (totalBytes > 0L) totalBytes else bytesReadTotal)
                ApkDownloadResult.Success(finalFile)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            partFile.delete()
            throw e
        } catch (e: UnknownHostException) {
            partFile.delete()
            ApkDownloadResult.Error("No internet connection. Download cancelled.")
        } catch (e: ConnectException) {
            partFile.delete()
            ApkDownloadResult.Error("No internet connection. Unable to download APK.")
        } catch (e: NoRouteToHostException) {
            partFile.delete()
            ApkDownloadResult.Error("No internet connection. Unable to download APK.")
        } catch (e: SocketTimeoutException) {
            partFile.delete()
            ApkDownloadResult.Error("Download timed out. Please check your connection and retry.")
        } catch (e: SocketException) {
            partFile.delete()
            ApkDownloadResult.Error("Connection lost during download. Please try again.")
        } catch (e: IOException) {
            partFile.delete()
            ApkDownloadResult.Error(
                "Download failed: ${e.message ?: "unable to save APK."}"
            )
        } catch (e: Exception) {
            partFile.delete()
            ApkDownloadResult.Error(
                "Download failed: ${e.message ?: "unexpected error."}"
            )
        }
    }

    internal fun parseVersionJson(rawJson: String): AppUpdateInfo? {
        return runCatching {
            val obj = JSONObject(rawJson)
            val versionName = obj.optString("versionName", "").trim()
            val versionCode = obj.optInt("versionCode", -1)
            val directApkUrl = obj.optString("directApkUrl", "").trim()
            if (versionName.isBlank() || versionCode <= 0 || !isAllowedDownloadUrl(directApkUrl)) {
                null
            } else {
                AppUpdateInfo(
                    versionName = versionName,
                    versionCode = versionCode,
                    directApkUrl = directApkUrl
                )
            }
        }.getOrNull()
    }

    internal fun isAllowedDownloadUrl(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        if (parsed.scheme == "https") return true
        val host = parsed.host.lowercase()
        return parsed.scheme == "http" && (host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2")
    }

    companion object {
        // Vercel serves this with Cache-Control: no-cache, must-revalidate,
        // unlike raw.githubusercontent (max-age=300 CDN cache).
        const val UPDATE_VERSION_URL =
            "https://multi-agent-prototype.vercel.app/app-update/version.json"
    }
}
