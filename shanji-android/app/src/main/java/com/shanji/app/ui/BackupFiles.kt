package com.shanji.app.ui

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import com.shanji.app.data.*
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.ui.common.IosProgressDialog
import java.time.LocalDate
import kotlinx.coroutines.*

internal class BackupActions(
    val create: () -> Unit,
    val restore: () -> Unit
)

/** Only ciphertext may survive the system file picker or a lock/unlock cycle. */
internal class CiphertextShelf : ViewModel() {
    class Item(val ledger: String, val owner: String, val count: Int, val file: ByteArray)
    var item: Item? = null
    fun discard() {
        item?.file?.fill(0)
        item = null
    }

    override fun onCleared() = discard()
}

private fun Context.activityOwner(): ViewModelStoreOwner {
    var ctx = this
    while (ctx is ContextWrapper && ctx !is ViewModelStoreOwner) ctx = ctx.baseContext
    return ctx as ViewModelStoreOwner
}

@Composable
internal fun backupFiles(
    ledger: String,
    db: AppDatabase,
    onExported: () -> Unit,
    onImported: (BackupManager.BackupData) -> Unit
): BackupActions {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shelf = remember(ctx) { ViewModelProvider(ctx.activityOwner())[CiphertextShelf::class.java] }
    var prompt by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf<ByteArray?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var restoreLedger by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    fun active() = ledger == Ledgers.id(ctx) && db === AppDatabase.getInstance(ctx)

    fun cancel() {
        locked?.fill(0)
        locked = null
        failure = null
        prompt = false
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = shelf.item
        shelf.item = null
        if (uri == null) {
            item?.file?.fill(0)
        } else if (item == null || item.ledger != ledger || !active() || item.owner != PersonalStore.scope(ctx)) {
            item?.file?.fill(0)
            AppSnack.show(ctx, "账本已切换或任务已中断，请重新备份")
        } else {
            progress = "正在保存"
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        check(active() && item.owner == PersonalStore.scope(ctx))
                        checkNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { it.write(item.file) }
                    }
                    if (active()) {
                        onExported()
                        AppSnack.show(ctx, "已加密备份 " + item.count + " 笔账单")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    AppSnack.show(ctx, "保存失败，请检查存储空间")
                } finally {
                    item.file.fill(0)
                    progress = null
                }
            }
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val target = restoreLedger
        restoreLedger = null
        if (uri != null && (target != ledger || !active())) {
            AppSnack.show(ctx, "账本已切换，请重新选择备份")
        } else if (uri != null) {
            progress = "正在读取"
            scope.launch {
                try {
                    val data = withContext(Dispatchers.IO) {
                        checkNotNull(ctx.contentResolver.openInputStream(uri)).use(EncryptedBackup::read)
                    }
                    if (!active()) return@launch
                    when (data) {
                        is EncryptedBackup.Selection.Plain -> onImported(data.data)
                        is EncryptedBackup.Selection.Protected -> {
                            locked = data.file
                            prompt = true
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppSnack.show(ctx, when (e) {
                        is BackupManager.SizeLimit, is EncryptedBackup.Unsupported -> e.message ?: "无法读取备份"
                        else -> "文件无法读取，请选择完整的闪记备份"
                    })
                } finally {
                    progress = null
                }
            }
        }
    }

    progress?.let { IosProgressDialog(it) }
    if (prompt && progress == null) {
        BackupPassword(restoring = locked != null, failure = failure, onCancel = ::cancel) { password ->
            val file = locked
            progress = if (file == null) "正在加密" else "正在解锁"
            scope.launch {
                try {
                    check(active())
                    if (file != null) {
                        val backup = withContext(Dispatchers.Default) { EncryptedBackup.unlock(file, password) }
                        cancel()
                        if (active()) onImported(backup)
                    } else {
                        val owner = PersonalStore.scope(ctx)
                        val item = withContext(Dispatchers.IO) {
                            val (count, bytes) = BookRestore.export(ctx, db, ledger)
                            try {
                                ensureActive()
                                CiphertextShelf.Item(ledger, owner, count, EncryptedBackup.seal(bytes, password))
                            } finally {
                                bytes.fill(0)
                            }
                        }
                        check(active() && owner == PersonalStore.scope(ctx))
                        cancel()
                        shelf.discard()
                        shelf.item = item
                        save.launch("闪记备份_" + LocalDate.now() + ".sjbk")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (file != null) {
                        failure = "密码错误或文件损坏，账本未改动"
                    } else {
                        shelf.discard()
                        cancel()
                        AppSnack.show(ctx, when (e) {
                            is BackupManager.SizeLimit -> "账本超过 16 MB，未导出。请保留本机数据"
                            is IllegalArgumentException -> "账本含异常记录，未生成备份"
                            else -> "加密备份未完成，请重试"
                        })
                    }
                } finally {
                    password.fill('\u0000')
                    progress = null
                }
            }
        }
    }
    return BackupActions(
        create = { cancel(); prompt = true },
        restore = {
            restoreLedger = ledger
            runCatching { open.launch(arrayOf("*/*")) }
                .onFailure {
                    restoreLedger = null
                    AppSnack.show(ctx, "无法打开系统文件选择器")
                }
        }
    )
}
