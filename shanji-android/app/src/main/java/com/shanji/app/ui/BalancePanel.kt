package com.shanji.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shanji.app.data.fmtAmount

private val panelLabel = Color(0xFFD4D4D7)

@Composable
internal fun BalancePanel(
    title: String, amount: Double, left: String, leftValue: Double,
    right: String, rightValue: Double, footnote: String? = null
) {
    var hidden by rememberSaveable { mutableStateOf(false) }
    fun money(value: Double) = if (hidden) "••••••" else "¥" + fmtAmount(value)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(
        Brush.linearGradient(listOf(Color(0xFF111112), Color(0xFF202022), Color(0xFF38383B)))
    )) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            repeat(14) { i ->
                val d = i * h * .031f
                drawPath(Path().apply {
                    moveTo(w * .49f, h + d)
                    cubicTo(w * .64f, h * .35f + d, w * .83f, h * .89f - d, w * 1.08f, -d)
                }, panelLabel.copy(alpha = .13f), style = Stroke(1.dp.toPx()))
            }
        }
        Column(Modifier.padding(start = 20.dp, top = 6.dp, end = 20.dp, bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = panelLabel, fontSize = 14.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = { hidden = !hidden }) {
                    Icon(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (hidden) "显示概览金额" else "隐藏概览金额", tint = panelLabel, modifier = Modifier.size(20.dp))
                }
            }
            val value = money(amount)
            Text(value, color = Color.White, fontWeight = FontWeight.SemiBold,
                fontSize = when { value.length > 13 -> 23.sp; value.length > 10 -> 30.sp; else -> 38.sp },
                lineHeight = 42.sp, letterSpacing = (-0.8).sp)
            Spacer(Modifier.height(15.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(left to leftValue, right to rightValue).forEach { (label, number) ->
                    Column(Modifier.weight(1f)) {
                        Text(label, color = panelLabel, fontSize = 12.sp)
                        Text(money(number), color = Color.White, fontWeight = FontWeight.Medium,
                            fontSize = if (money(number).length > 11) 13.sp else 17.sp)
                    }
                }
            }
            if (footnote != null && !hidden) {
                HorizontalDivider(Modifier.padding(vertical = 11.dp), color = panelLabel.copy(alpha = .22f))
                Text(footnote, color = Color.White, fontSize = 13.sp)
            }
        }
    }
}

internal fun transactionIcon(type: String, category: String) = when (type) {
    "adjust" -> Icons.Outlined.Tune
    "transfer" -> Icons.Outlined.SwapHoriz
    "income" -> when (category) {
        "in_salary" -> Icons.Outlined.Work
        "in_bonus" -> Icons.Outlined.EmojiEvents
        "in_parttime" -> Icons.Outlined.Schedule
        "in_invest" -> Icons.Outlined.ShowChart
        "in_reimburse" -> Icons.Outlined.ReceiptLong
        "in_gift" -> Icons.Outlined.CardGiftcard
        else -> Icons.Outlined.AccountBalanceWallet
    }
    else -> when (category) {
        "dining" -> Icons.Outlined.Restaurant
        "transport" -> Icons.Outlined.DirectionsBus
        "shopping" -> Icons.Outlined.ShoppingBag
        "daily" -> Icons.Outlined.Home
        "entertainment" -> Icons.Outlined.Headphones
        "health" -> Icons.Outlined.LocalHospital
        "education" -> Icons.Outlined.School
        else -> Icons.Outlined.MoreHoriz
    }
}

internal fun profileActionIcon(index: Int) = when (index) {
    0 -> Icons.Outlined.PieChart
    1 -> Icons.Outlined.Flag
    2 -> Icons.Outlined.EventRepeat
    else -> Icons.Outlined.Bolt
}
