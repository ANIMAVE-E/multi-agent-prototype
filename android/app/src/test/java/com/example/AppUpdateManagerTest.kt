package com.example

import com.example.data.network.ApkDownloadResult
import com.example.data.network.AppUpdateManager
import com.example.data.network.UpdateCheckResult
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.UnknownHostException
import kotlin.io.path.createTempDirectory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateManagerTest {

    private fun clientWithInterceptor(block: (Interceptor.Chain) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> block(chain) })
            .build()
    }

    @Test
    fun updateVersionUrl_matchesExpectedGithubRawEndpoint() {
        assertEquals(
            "https://raw.githubusercontent.com/ANIMAVE-E/multi-agent-prototype/main/app-update/version.json",
            AppUpdateManager.UPDATE_VERSION_URL
        )
    }

    @Test
    fun checkForUpdates_returnsAvailableWhenRemoteVersionCodeIsNewer() = runTest {
        val client = clientWithInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"versionName":"1.6.0","versionCode":41,"directApkUrl":"https://github.com/ANIMAVE-E/multi-agent-prototype/releases/download/v1.6.0/app-release.apk"}"""
                        .toResponseBody("application/json".toMediaType())
                )
                .build()
        }
        val manager = AppUpdateManager(baseClient = client)

        val result = manager.checkForUpdates(currentVersionCode = 40)
        assertTrue(result is UpdateCheckResult.Available)
        val info = (result as UpdateCheckResult.Available).info
        assertEquals("1.6.0", info.versionName)
        assertEquals(41, info.versionCode)
        assertTrue(info.directApkUrl.startsWith("https://"))
    }

    @Test
    fun checkForUpdates_returnsUpToDateWhenSameOrOlderVersionCode() = runTest {
        val sameClient = clientWithInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"versionName":"1.5.2","versionCode":40,"directApkUrl":"https://example.com/app.apk"}"""
                        .toResponseBody("application/json".toMediaType())
                )
                .build()
        }
        val sameResult = AppUpdateManager(baseClient = sameClient).checkForUpdates(currentVersionCode = 40)
        assertTrue(sameResult is UpdateCheckResult.UpToDate)

        val olderClient = clientWithInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"versionName":"1.5.1","versionCode":39,"directApkUrl":"https://example.com/app.apk"}"""
                        .toResponseBody("application/json".toMediaType())
                )
                .build()
        }
        val olderResult = AppUpdateManager(baseClient = olderClient).checkForUpdates(currentVersionCode = 40)
        assertTrue(olderResult is UpdateCheckResult.UpToDate)
    }

    @Test
    fun checkForUpdates_handlesOfflineAndHttpErrorsClearly() = runTest {
        val offlineClient = clientWithInterceptor {
            throw UnknownHostException("raw.githubusercontent.com")
        }
        val offlineResult = AppUpdateManager(baseClient = offlineClient).checkForUpdates(40)
        assertTrue(offlineResult is UpdateCheckResult.Error)
        assertTrue(
            (offlineResult as UpdateCheckResult.Error).message.contains("No internet", ignoreCase = true)
        )

        val httpErrorClient = clientWithInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(404)
                .message("Not Found")
                .body("".toResponseBody("text/plain".toMediaType()))
                .build()
        }
        val httpResult = AppUpdateManager(baseClient = httpErrorClient).checkForUpdates(40)
        assertTrue(httpResult is UpdateCheckResult.Error)
        assertTrue((httpResult as UpdateCheckResult.Error).message.contains("404"))
    }

    @Test
    fun downloadApk_streamsBytesWithProgressToCacheDirectory() = runTest {
        val payload = ByteArray(48 * 1024) { (it % 251).toByte() }
        val client = clientWithInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                .build()
        }
        val tempCacheDir: File = createTempDirectory("apk_update_test").toFile()
        try {
            val manager = AppUpdateManager(baseClient = client)
            val progressReports = mutableListOf<Pair<Long, Long>>()

            val result = manager.downloadApk(
                apkUrl = "https://github.com/ANIMAVE-E/multi-agent-prototype/releases/download/v1.6.0/app.apk",
                cacheDir = tempCacheDir
            ) { read, total ->
                progressReports.add(read to total)
            }

            assertTrue(result is ApkDownloadResult.Success)
            val file = (result as ApkDownloadResult.Success).apkFile
            assertTrue(file.exists())
            assertEquals(payload.size.toLong(), file.length())
            assertTrue(progressReports.isNotEmpty())
            assertEquals(payload.size.toLong(), progressReports.last().first)
        } finally {
            tempCacheDir.deleteRecursively()
        }
    }
}
