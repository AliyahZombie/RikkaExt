package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert02
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.FolderLinks
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.InvalidStorageMountPathException
import me.rerere.rikkahub.data.model.WorkspaceStorageMount
import me.rerere.rikkahub.data.model.isAccessibleMountDirectory
import me.rerere.rikkahub.data.model.normalizeStorageMountPath
import me.rerere.rikkahub.data.model.sharedStorageRoot
import me.rerere.rikkahub.data.model.usesScopedWorkspaceStorage
import me.rerere.rikkahub.data.model.workspaceSdcardDirectory
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.utils.getActivity

private enum class StorageAction { ENABLE_SDCARD, ADD_FOLDER, GRANT_ONLY }

private val legacyPermissions = arrayOf(
    Manifest.permission.READ_EXTERNAL_STORAGE,
    Manifest.permission.WRITE_EXTERNAL_STORAGE,
)

private fun Context.hasMountAccess(): Boolean = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Environment.isExternalStorageManager()
    usesScopedWorkspaceStorage() -> true
    else -> legacyPermissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
}

@Composable
internal fun WorkspaceStorageMountCard(
    workspace: WorkspaceEntity?,
    onMountSdcardChange: (Boolean) -> Unit,
    onMountsChange: (List<WorkspaceStorageMount>) -> Unit,
) {
    val context = LocalContext.current
    val mounts = workspace?.storageMountList().orEmpty()
    val scoped = usesScopedWorkspaceStorage()
    val allFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    var hasPermission by remember { mutableStateOf(context.hasMountAccess()) }
    var scopedDir by remember { mutableStateOf(if (scoped) context.workspaceSdcardDirectory() else null) }
    var pending by rememberSaveable(workspace?.id) { mutableStateOf<StorageAction?>(null) }
    var openSettings by rememberSaveable { mutableStateOf(false) }
    // null: 不显示; -1: 新增; 其余: 编辑对应下标
    var editingIndex by rememberSaveable(workspace?.id) { mutableStateOf<Int?>(null) }

    LifecycleResumeEffect(Unit) {
        hasPermission = context.hasMountAccess()
        if (scoped) scopedDir = context.workspaceSdcardDirectory()
        onPauseOrDispose { }
    }

    fun perform(action: StorageAction) {
        when (action) {
            StorageAction.ENABLE_SDCARD -> onMountSdcardChange(true)
            StorageAction.ADD_FOLDER -> editingIndex = -1
            StorageAction.GRANT_ONLY -> Unit
        }
    }

    fun finishRequest() {
        val action = pending
        pending = null
        hasPermission = context.hasMountAccess()
        if (hasPermission && action != null && workspace != null) perform(action)
    }

    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        finishRequest()
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        finishRequest()
        openSettings = !hasPermission && legacyPermissions.any {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED &&
                context.getActivity()?.shouldShowRequestPermissionRationale(it) == false
        }
    }

    fun requestAccess(action: StorageAction) {
        if (context.hasMountAccess()) {
            perform(action)
            return
        }
        pending = action
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || openSettings) {
            if (!settings.openStorageSettings(context)) pending = null
        } else {
            permissions.launch(legacyPermissions)
        }
    }

    CardGroup(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.workspace_detail_storage_title))
                Text(
                    text = stringResource(R.string.workspace_detail_storage_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) {
        switchItem(
            checked = workspace?.mountSdcard == true,
            enabled = workspace != null && (!scoped || scopedDir != null || workspace.mountSdcard),
            onCheckedChange = { enabled ->
                if (enabled) requestAccess(StorageAction.ENABLE_SDCARD) else onMountSdcardChange(false)
            },
            leadingContent = { CardGroupIcon(HugeIcons.FolderLinks) },
            headlineContent = { Text(stringResource(R.string.workspace_detail_mount_sdcard)) },
            supportingContent = {
                Text(
                    when {
                        !scoped -> stringResource(R.string.workspace_detail_mount_sdcard_desc)
                        scopedDir == null -> stringResource(R.string.workspace_detail_storage_path_unavailable)
                        else -> stringResource(R.string.workspace_detail_storage_scoped, scopedDir?.absolutePath.orEmpty())
                    }
                )
            },
        )
        if (!hasPermission) {
            item(
                onClick = { requestAccess(StorageAction.GRANT_ONLY) },
                leadingContent = { CardGroupIcon(HugeIcons.Alert02) },
                headlineContent = {
                    Text(
                        stringResource(
                            if (allFiles) R.string.workspace_detail_storage_permission_missing
                            else R.string.workspace_detail_storage_legacy_permission
                        )
                    )
                },
                supportingContent = {
                    Text(
                        stringResource(
                            when {
                                allFiles -> R.string.workspace_detail_storage_permission_missing_desc
                                openSettings -> R.string.permission_go_to_settings
                                else -> R.string.workspace_detail_storage_legacy_permission_desc
                            }
                        )
                    )
                },
            )
        }
        mounts.forEachIndexed { index, mount ->
            item(
                onClick = { editingIndex = index },
                leadingContent = { CardGroupIcon(HugeIcons.FolderLinks) },
                headlineContent = {
                    Text(
                        text = mount.path,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    Text(
                        stringResource(
                            if (mount.writable) {
                                R.string.workspace_detail_storage_writable
                            } else {
                                R.string.workspace_detail_storage_needs_approval
                            }
                        )
                    )
                },
            )
        }
        item(
            onClick = if (workspace != null) {
                { requestAccess(StorageAction.ADD_FOLDER) }
            } else {
                null
            },
            leadingContent = { CardGroupIcon(HugeIcons.FolderAdd) },
            headlineContent = { Text(stringResource(R.string.workspace_detail_storage_add)) },
        )
    }

    editingIndex?.let { index ->
        val editing = mounts.getOrNull(index)
        StorageMountDialog(
            initial = editing,
            defaultPath = scopedDir?.absolutePath ?: sharedStorageRoot(),
            onDismiss = { editingIndex = null },
            onConfirm = { mount ->
                onMountsChange(
                    if (editing == null) mounts + mount else mounts.toMutableList().apply { this[index] = mount }
                )
                editingIndex = null
            },
            onDelete = editing?.let {
                {
                    onMountsChange(mounts.filterIndexed { i, _ -> i != index })
                    editingIndex = null
                }
            },
        )
    }
}

@Composable
private fun StorageMountDialog(
    initial: WorkspaceStorageMount?,
    defaultPath: String,
    onDismiss: () -> Unit,
    onConfirm: (WorkspaceStorageMount) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var path by rememberSaveable { mutableStateOf(initial?.path ?: "$defaultPath/") }
    var writable by rememberSaveable { mutableStateOf(initial?.writable ?: false) }
    // 选择器返回的目录无法换算成路径 / 保存时目录不可访问; 改动路径后清除
    var pickFailed by rememberSaveable { mutableStateOf(false) }
    var unavailable by rememberSaveable { mutableStateOf(false) }
    val normalizedPath = runCatching { normalizeStorageMountPath(path, defaultPath) }
    val pathError = when ((normalizedPath.exceptionOrNull() as? InvalidStorageMountPathException)?.reason) {
        null -> null
        InvalidStorageMountPathException.Reason.NOT_ABSOLUTE ->
            stringResource(R.string.workspace_detail_storage_path_not_absolute)

        InvalidStorageMountPathException.Reason.OUTSIDE_STORAGE ->
            stringResource(R.string.workspace_detail_storage_path_outside, "$defaultPath/Documents")
    }
    val errorText = when {
        pickFailed -> stringResource(R.string.workspace_detail_storage_pick_failed)
        pathError != null -> pathError
        unavailable -> stringResource(R.string.workspace_detail_storage_path_unavailable)
        else -> null
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val picked = uri.toStoragePath()
        pickFailed = picked == null
        unavailable = false
        if (picked != null) path = picked
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.workspace_detail_storage_add else R.string.workspace_detail_storage_edit
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = path,
                    onValueChange = {
                        path = it
                        pickFailed = false
                        unavailable = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.workspace_detail_storage_path)) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    isError = errorText != null,
                    supportingText = errorText?.let { message -> { Text(message) } },
                    maxLines = 3,
                )
                FilledTonalButton(
                    onClick = { folderPicker.launch(null) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = HugeIcons.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.workspace_detail_storage_pick_folder))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.workspace_detail_storage_writable),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(R.string.workspace_detail_storage_writable_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = writable, onCheckedChange = { writable = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val target = normalizedPath.getOrNull() ?: return@TextButton
                    // 新路径要能访问, 否则 PRoot 会跳过挂载; 原有路径不再校验, 失效时仍能改开关
                    if (target != initial?.path && !isAccessibleMountDirectory(target)) {
                        unavailable = true
                    } else {
                        onConfirm(WorkspaceStorageMount(path = target, writable = writable))
                    }
                },
                enabled = pathError == null && !unavailable,
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            Row {
                onDelete?.let {
                    TextButton(onClick = it) {
                        Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    )
}

private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

/** 系统文件选择器返回的目录 URI 转成真实路径, 只认外部存储提供方, 其他来源 (如网盘) 返回 null */
private fun Uri.toStoragePath(): String? {
    if (authority != EXTERNAL_STORAGE_AUTHORITY) return null
    val documentId = runCatching { DocumentsContract.getTreeDocumentId(this) }.getOrNull() ?: return null
    val volume = documentId.substringBefore(':')
    val relative = documentId.substringAfter(':', "").trim('/')
    val base = when {
        // primary 指当前用户自己的共享存储
        volume.equals("primary", ignoreCase = true) -> sharedStorageRoot()
        // 部分系统的「文档」入口
        volume.equals("home", ignoreCase = true) -> "${sharedStorageRoot()}/${Environment.DIRECTORY_DOCUMENTS}"
        volume.isNotBlank() -> "/storage/$volume"
        else -> return null
    }
    return if (relative.isEmpty()) base else "$base/$relative"
}

private fun ActivityResultLauncher<Intent>.openStorageSettings(context: Context): Boolean {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    val intents = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            add(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri))
            add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        } else {
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
    }
    for (intent in intents) {
        try {
            launch(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // 部分定制系统没有单个应用的授权页，尝试总列表。
        } catch (_: SecurityException) {
            // 部分设备不允许第三方应用直接打开授权页。
        }
    }
    return false
}
