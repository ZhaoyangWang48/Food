package com.yanxu.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.data.*
import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.min

/** Food art is reused unchanged. Category overlays are deliberately drawn on a 16-cell grid. */
@Composable
fun DiningRestrictionBadges(person: JSONObject, modifier: Modifier = Modifier, maxVisible: Int = 2) {
    val badges = diningRestrictionBadges(person.personTextValues("allergies"),
        person.personTextValues("dietaryRestrictions"), person.dislikedNameValues())
    if (badges.isEmpty()) return
    val visibleCount = maxVisible.coerceIn(1, 2)
    val compact = visibleCount == 1
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        badges.take(visibleCount).forEach { badge ->
            Box(Modifier.size(if (compact) 20.dp else 26.dp)
                .testTag("dining-badge-${badge.kind}-${badge.text}")
                .clearAndSetSemantics { contentDescription = badge.description }) {
                if (badge.assetKey != null) PixelAsset(badge.assetKey, badge.text, Modifier.fillMaxSize()) {
                    PixelRestrictionMark(badge.kind, Modifier.fillMaxSize())
                }
                // Mapped allergies get a corner alert; a food prohibition remains a full-size ring.
                val overlay = if (badge.assetKey != null && badge.kind != DiningRestrictionKind.DIETARY)
                    Modifier.size(if (compact) 10.dp else 13.dp).align(Alignment.BottomEnd) else Modifier.fillMaxSize()
                PixelRestrictionMark(badge.kind, overlay)
            }
        }
        if (badges.size > visibleCount) Text("+${badges.size - visibleCount}",
            Modifier.clearAndSetSemantics { contentDescription = "另有${badges.size - visibleCount}项饮食信息，点击人员查看完整内容" },
            style = if (compact) MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp)
                else MaterialTheme.typography.labelSmall,
            maxLines = 1, softWrap = false, color = Color(0xFF644D3B))
    }
}

@Composable
private fun PixelRestrictionMark(kind: DiningRestrictionKind, modifier: Modifier) {
    Canvas(modifier) {
        val cell = floor(min(size.width, size.height) / 16f).coerceAtLeast(1f)
        val origin = Offset((size.width - cell * 16f) / 2f, (size.height - cell * 16f) / 2f)
        fun pixel(x: Int, y: Int, color: Color) = drawRect(color, origin + Offset(x * cell, y * cell), Size(cell, cell))
        when (kind) {
            DiningRestrictionKind.DIETARY -> {
                val red = Color(0xFFB7382D)
                // Stepped octagonal ring, plus the red diagonal slash; never a smooth vector icon.
                val edge = intArrayOf(5, 3, 2, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 2, 3, 5)
                for (y in 0..15) for (x in 0..15) {
                    val outside = x < edge[y] || x > 15 - edge[y]
                    if (!outside && (y < 2 || y > 13 || x <= edge[y] + 1 || x >= 14 - edge[y] || kotlin.math.abs(x - y) <= 1)) pixel(x, y, red)
                }
            }
            DiningRestrictionKind.ALLERGY -> {
                val dark = Color(0xFF654323)
                val amber = Color(0xFFF0BB47)
                for (y in 1..14) {
                    val left = (15 - y) / 2
                    for (x in left..15 - left) pixel(x, y, if (x == left || x == 15 - left || y == 14) dark else amber)
                }
                for (y in 5..9) { pixel(7, y, dark); pixel(8, y, dark) }
                for (x in 7..8) pixel(x, 12, dark)
            }
            DiningRestrictionKind.DISLIKE -> {
                val slate = Color(0xFF5F6F72)
                val cream = Color(0xFFF2EAD6)
                // A neutral speech bubble with a minus, distinct from both hard-limit marks.
                for (y in 2..12) for (x in 1..14) pixel(x, y,
                    if (y == 2 || y == 12 || x == 1 || x == 14) slate else cream)
                for (x in 4..6) pixel(x, 13, slate)
                for (y in 7..8) for (x in 5..10) pixel(x, y, slate)
            }
        }
    }
}
