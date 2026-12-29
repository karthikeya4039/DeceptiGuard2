package com.example.myapplication.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.domain.RiskBand

val AppNavyDark = Color(0xFF0A192F)
val AppShieldAccent = Color(0xFF3B82F6)
val AppBackgroundGrey = Color(0xFFF8FAFC)
val AppCardWhite = Color(0xFFFFFFFF)
val AppBorderSubtle = Color(0xFFE2E8F0)
val AppTextDark = Color(0xFF0F172A)
val AppTextMuted = Color(0xFF64748B)
val AppSafeGreen = Color(0xFF10B981)
val AppSuspiciousAmber = Color(0xFFF59E0B)
val AppHighRiskRed = Color(0xFFEF4444)

fun colorForScore(score: Int, isOverride: Boolean = false): Color {
    if (isOverride) return AppSafeGreen
    if (score < 0) return AppTextMuted
    return when (RiskBand.fromScore(score)) {
        RiskBand.CRITICAL, RiskBand.HIGH -> AppHighRiskRed
        RiskBand.MEDIUM, RiskBand.LOW -> AppSuspiciousAmber
        RiskBand.SAFE -> AppSafeGreen
    }
}

fun plainLanguageReason(raw: String): String {
    val lower = raw.lowercase()
    return when {
        "shortener" in lower -> "Uses a shortened link that hides the real destination website."
        "high-risk domain" in lower || "tld" in lower -> "Uses a high-risk domain suffix often seen in scam campaigns."
        "brand name" in lower -> "Contains a familiar bank or brand name on an unverified website address."
        "unverified domain" in lower -> "Points to an unverified web address rather than an official domain."
        "unencrypted http" in lower -> "Uses an unencrypted HTTP link instead of HTTPS."
        "credential" in lower || "otp" in lower -> "Asks you to share or enter sensitive codes, passwords, or account details."
        "urgent account" in lower || "kyc" in lower -> "Creates false urgency around account suspension or KYC verification."
        "prize" in lower || "lottery" in lower || "reward" in lower -> "Uses an unexpected prize, cashback, or refund lure."
        "delivery" in lower || "parcel" in lower -> "Uses a parcel or delivery alert to push a suspicious link."
        "payment" in lower -> "Asks for money or payment details tied to a suspicious offer."
        else -> raw
    }
}

@Composable
fun RiskGaugeCard(
    score: Int,
    severity: String,
    reasons: List<String>,
    offline: Boolean = false,
    onQuarantine: (() -> Unit)? = null,
    onReportFalsePositive: (() -> Unit)? = null
) {
    val accent = colorForScore(score)
    val animatedProgress by animateFloatAsState(
        targetValue = (score.coerceIn(0, 100)) / 100f,
        animationSpec = tween(durationMillis = 500),
        label = "RiskGauge"
    )
    val band = RiskBand.fromScore(score)

    Surface(
        color = accent.copy(alpha = 0.08f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "$severity • ${band.rangeText}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = accent
                    )
                    if (offline) {
                        Surface(
                            color = AppSuspiciousAmber.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Offline Mode",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = AppSuspiciousAmber,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "$score / 100",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = accent
                )
            }

            LinearProgressIndicator(
                progress = { animatedProgress },
                color = accent,
                trackColor = accent.copy(alpha = 0.18f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            reasons.distinct().forEach { reason ->
                Text(
                    text = "• ${plainLanguageReason(reason)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (onQuarantine != null || onReportFalsePositive != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onQuarantine != null) {
                        Button(
                            onClick = onQuarantine,
                            colors = ButtonDefaults.buttonColors(containerColor = AppHighRiskRed),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Quarantine", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (onReportFalsePositive != null) {
                        OutlinedButton(
                            onClick = onReportFalsePositive,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("False Positive", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DiagnosticRow(
    label: String,
    status: String,
    pass: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Surface(
            color = if (pass) AppSafeGreen.copy(alpha = 0.12f) else AppSuspiciousAmber.copy(alpha = 0.14f),
            shape = RoundedCornerShape(4.dp)
        ) {
            Text(
                text = status,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (pass) AppSafeGreen else AppSuspiciousAmber,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
fun TelemetryBadge(text: String, active: Boolean, color: Color) {
    Surface(
        color = if (active) color.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) color else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun MetricItem(value: String, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = color)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EmptyStateCard(title: String, subtitle: String) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(AppShieldAccent.copy(alpha = 0.4f))
            )
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
