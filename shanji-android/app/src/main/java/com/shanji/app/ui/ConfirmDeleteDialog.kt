package com.shanji.app.ui

import androidx.compose.runtime.Composable
import com.shanji.app.ui.common.IosAlert

/**
 * 删除类操作的二次确认共用件（U3+U4+U8）：
 * 标题含对象名、正文写清后果；「删除」红色动作在右，「取消」在左。
 */
@Composable
fun ConfirmDeleteDialog(
    title: String,
    message: String,
    confirmLabel: String = "删除",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    IosAlert(
        title = title,
        message = message,
        confirmText = confirmLabel,
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}