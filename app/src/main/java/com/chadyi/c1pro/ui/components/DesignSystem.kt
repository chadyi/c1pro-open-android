package com.chadyi.c1pro.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chadyi.c1pro.ui.theme.AppColors

@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color)
    )
}

/**
 * Sleek Orca / iOS-style segmented control replacing bulky Material FilterChips & TabRows.
 */
@Composable
fun SegmentedPillBar(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.SurfaceMuted)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled) { onSelected(idx) },
                shape = RoundedCornerShape(8.dp),
                color = if (selected) AppColors.Surface else Color.Transparent,
                shadowElevation = if (selected) 1.dp else 0.dp
            ) {
                Box(
                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) AppColors.Ink else AppColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Clean borderless inset grouped container (Apple / Orca / Linear mobile settings pattern).
 */
@Composable
fun GroupedSection(
    title: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = AppColors.TextTertiary,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = AppColors.Surface
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextTertiary,
                modifier = Modifier.padding(start = 6.dp, top = 6.dp, end = 6.dp)
            )
        }
    }
}

@Composable
fun InsetDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        thickness = 0.5.dp,
        color = AppColors.Hairline
    )
}

@Composable
fun GroupedNavRow(
    icon: ImageVector,
    title: String,
    valueText: String = "",
    subtitle: String? = null,
    badgeColor: Color? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = AppColors.Ink
        )
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (badgeColor != null) {
            StatusDot(badgeColor)
            Spacer(Modifier.width(6.dp))
        }
        if (valueText.isNotBlank()) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 4.dp)
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = AppColors.TextTertiary
        )
    }
}

@Composable
fun GroupedSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AppColors.TextTertiary)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AppColors.Ink,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = AppColors.Hairline,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
fun PillTag(
    text: String,
    bgColor: Color = AppColors.SurfaceMuted,
    textColor: Color = AppColors.TextSecondary,
    onClick: (() -> Unit)? = null
) {
    Surface(
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
        shape = RoundedCornerShape(999.dp),
        color = bgColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1
        )
    }
}

/**
 * Clean native Markdown renderer for AI meeting summaries.
 * Formats headings, bullet lists, action checklists, inline bold, and renders clickable [MM:SS] timestamps.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkdownSummaryView(
    markdown: String,
    onTimestampClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val lines = markdown.replace("\r\n", "\n").split("\n")
    val tsRegex = Regex("\\[(\\d{1,2}:\\d{2}(?::\\d{2})?)\\]")

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                Spacer(Modifier.height(2.dp))
                continue
            }

            // Detect inline timestamps on this line for one-tap jump pills
            val timestamps = tsRegex.findAll(trimmed).mapNotNull { m ->
                val str = m.groupValues[1]
                parseTimestampToMs(str)?.let { ms -> str to ms }
            }.distinctBy { it.first }.toList()

            when {
                trimmed.startsWith("### ") -> {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = renderInlineBold(trimmed.removePrefix("### ").trim()),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.Ink
                    )
                }

                trimmed.startsWith("## ") -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = renderInlineBold(trimmed.removePrefix("## ").trim()),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.Ink
                    )
                }

                trimmed.startsWith("# ") -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = renderInlineBold(trimmed.removePrefix("# ").trim()),
                        style = MaterialTheme.typography.titleLarge,
                        color = AppColors.Ink
                    )
                }

                trimmed == "---" || trimmed == "***" -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        thickness = 0.5.dp,
                        color = AppColors.Hairline
                    )
                }

                trimmed.startsWith("- [ ] ") || trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") -> {
                    val done = !trimmed.startsWith("- [ ] ")
                    val content = trimmed.drop(6).trim()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 5.dp)
                                .size(13.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (done) AppColors.Ink else AppColors.SurfaceMuted)
                        )
                        Text(
                            text = renderInlineBold(content),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (done) AppColors.TextTertiary else AppColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val content = trimmed.drop(2).trim()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 9.dp)
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(AppColors.TextTertiary)
                        )
                        Text(
                            text = renderInlineBold(content),
                            style = MaterialTheme.typography.bodyLarge,
                            color = AppColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                else -> {
                    Text(
                        text = renderInlineBold(trimmed),
                        style = MaterialTheme.typography.bodyLarge,
                        color = AppColors.TextPrimary
                    )
                }
            }

            if (timestamps.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(start = 12.dp)
                ) {
                    timestamps.forEach { (label, ms) ->
                        Surface(
                            modifier = Modifier.clickable { onTimestampClick(ms) },
                            shape = RoundedCornerShape(6.dp),
                            color = AppColors.LinkBlueBg
                        ) {
                            Text(
                                text = "回听 $label",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium,
                                color = AppColors.LinkBlue
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun renderInlineBold(text: String) = buildAnnotatedString {
    val parts = text.split("**")
    parts.forEachIndexed { index, part ->
        if (index % 2 == 1) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = AppColors.Ink)) {
                append(part)
            }
        } else {
            append(part)
        }
    }
}

private fun parseTimestampToMs(raw: String): Long? {
    val parts = raw.split(":").mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        2 -> (parts[0] * 60L + parts[1]) * 1000L
        3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
        else -> null
    }
}
