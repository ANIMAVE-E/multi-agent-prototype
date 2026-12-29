package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.ui.AppUpdateUiState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MultiAgentThemeTokens
import java.io.File
import java.util.Locale

@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onWaitingForPermission: (Boolean) -> Unit,
    onInstallerError: (String) -> Unit
) {
    val semantic = MultiAgentThemeTokens.semantic
    val context = LocalContext.current

    val installPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val readyState = state as? AppUpdateUiState.ReadyToInstall ?: return@rememberLauncherForActivityResult
        if (canRequestInstallPackages(context)) {
            onWaitingForPermission(false)
            launchApkInstaller(
                context = context,
                apkFile = File(readyState.apkFilePath),
                onError = onInstallerError
            )
        } else {
            onWaitingForPermission(true)
        }
    }

    val requestPermissionOrInstall: (AppUpdateUiState.ReadyToInstall) -> Unit = { readyState ->
        val apkFile = File(readyState.apkFilePath)
        if (!apkFile.exists()) {
            onInstallerError("Downloaded APK file is missing. Please download the update again.")
        } else if (!canRequestInstallPackages(context)) {
            onWaitingForPermission(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                )
                runCatching {
                    installPermissionLauncher.launch(settingsIntent)
                }.onFailure { err ->
                    onInstallerError(
                        "Unable to open 'Install unknown apps' settings: ${err.message ?: "check system settings"}"
                    )
                }
            }
        } else {
            onWaitingForPermission(false)
            launchApkInstaller(
                context = context,
                apkFile = apkFile,
                onError = onInstallerError
            )
        }
    }

    val readyApkPath = (state as? AppUpdateUiState.ReadyToInstall)?.apkFilePath
    LaunchedEffect(readyApkPath) {
        val readyState = state as? AppUpdateUiState.ReadyToInstall ?: return@LaunchedEffect
        if (!readyState.waitingForInstallPermission) {
            requestPermissionOrInstall(readyState)
        }
    }

    val titleText = when (state) {
        is AppUpdateUiState.Available -> "Update available"
        is AppUpdateUiState.Downloading -> "Downloading update"
        is AppUpdateUiState.ReadyToInstall -> "Ready to install"
        is AppUpdateUiState.Error -> "Update failed"
        else -> "App update"
    }

    AlertDialog(
        onDismissRequest = {
            if (state !is AppUpdateUiState.Downloading) {
                onDismiss()
            }
        },
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 0.dp,
        containerColor = semantic.cardContainer,
        titleContentColor = semantic.textPrimary,
        textContentColor = semantic.textSecondary,
        title = {
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.testTag("update_dialog_title")
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                when (state) {
                    is AppUpdateUiState.Available -> {
                        VersionSummaryBox(
                            currentVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            newVersion = "${state.info.versionName} (${state.info.versionCode})"
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "A newer version is available. Download the APK now and launch the Android installer.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.textSecondary
                        )
                    }

                    is AppUpdateUiState.Downloading -> {
                        VersionSummaryBox(
                            currentVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            newVersion = "${state.info.versionName} (${state.info.versionCode})"
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        val fraction = state.progressFraction
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                color = semantic.textPrimary,
                                trackColor = semantic.inputContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .testTag("update_download_progress")
                            )
                        } else {
                            LinearProgressIndicator(
                                color = semantic.textPrimary,
                                trackColor = semantic.inputContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .testTag("update_download_progress")
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        val progressText = if (state.totalBytes > 0L && fraction != null) {
                            val pct = (fraction * 100f).toInt().coerceIn(0, 100)
                            "Downloading APK… $pct% (${formatBytesMb(state.bytesDownloaded)} / ${formatBytesMb(state.totalBytes)})"
                        } else {
                            "Downloading APK… ${formatBytesMb(state.bytesDownloaded)}"
                        }
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                            color = semantic.textSecondary,
                            modifier = Modifier.testTag("update_download_progress_text")
                        )
                    }

                    is AppUpdateUiState.ReadyToInstall -> {
                        VersionSummaryBox(
                            currentVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            newVersion = "${state.info.versionName} (${state.info.versionCode})"
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (state.waitingForInstallPermission) {
                                "Allow 'Install unknown apps' for Multi Agent in Android settings, then tap Install now."
                            } else {
                                "Download complete. Tap Install now if the Android installer did not open automatically."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (state.waitingForInstallPermission) semantic.amber else semantic.textSecondary
                        )
                    }

                    is AppUpdateUiState.Error -> {
                        state.info?.let { info ->
                            VersionSummaryBox(
                                currentVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                newVersion = "${info.versionName} (${info.versionCode})"
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.red,
                            modifier = Modifier.testTag("update_dialog_error")
                        )
                    }

                    else -> Unit
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (state) {
                    is AppUpdateUiState.Available -> {
                        OutlinedPillButton(
                            text = "Later",
                            onClick = onDismiss,
                            testTag = "update_later_button"
                        )
                        PrimaryPillButton(
                            text = "Download",
                            onClick = onDownload,
                            testTag = "update_download_button"
                        )
                    }

                    is AppUpdateUiState.Downloading -> {
                        OutlinedPillButton(
                            text = "Cancel",
                            onClick = onCancelDownload,
                            testTag = "update_cancel_download_button"
                        )
                    }

                    is AppUpdateUiState.ReadyToInstall -> {
                        OutlinedPillButton(
                            text = "Close",
                            onClick = onDismiss,
                            testTag = "update_close_button"
                        )
                        PrimaryPillButton(
                            text = if (state.waitingForInstallPermission) "Allow & install" else "Install now",
                            onClick = { requestPermissionOrInstall(state) },
                            testTag = "update_install_button"
                        )
                    }

                    is AppUpdateUiState.Error -> {
                        OutlinedPillButton(
                            text = "Close",
                            onClick = onDismiss,
                            testTag = "update_close_button"
                        )
                        if (state.info != null) {
                            PrimaryPillButton(
                                text = "Retry",
                                onClick = onDownload,
                                testTag = "update_retry_button"
                            )
                        }
                    }

                    else -> {
                        OutlinedPillButton(
                            text = "Close",
                            onClick = onDismiss,
                            testTag = "update_close_button"
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun VersionSummaryBox(
    currentVersion: String,
    newVersion: String
) {
    val semantic = MultiAgentThemeTokens.semantic
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = semantic.inputContainer,
        border = BorderStroke(1.dp, semantic.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Current",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary
                )
                Text(
                    text = "v$currentVersion",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                    color = semantic.textSecondary
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Available",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary
                )
                Text(
                    text = "v$newVersion",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = semantic.green
                )
            }
        }
    }
}

internal fun canRequestInstallPackages(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.packageManager.canRequestPackageInstalls()
    } else {
        true
    }
}

internal fun launchApkInstaller(
    context: Context,
    apkFile: File,
    onError: (String) -> Unit
) {
    runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }.onFailure { err ->
        onError("Unable to open Android installer: ${err.message ?: "no installer available."}")
    }
}

private fun formatBytesMb(bytes: Long): String {
    if (bytes <= 0L) return "0.0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
