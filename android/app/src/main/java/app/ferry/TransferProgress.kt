package app.ferry

import android.content.Context
import android.os.SystemClock
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

val Transfer.fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 1f

/** "12 MB of 80 MB · 8.1 MB/s · 9 s left", or who it's from/to before the speed settles. */
fun Transfer.describe(context: Context): String {
    fun bytes(count: Long) = Formatter.formatShortFileSize(context, count)
    val parts = mutableListOf("${bytes(done)} of ${bytes(total)}")
    val elapsed = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
    // Speed jumps around in the first moment, so it only shows after a second.
    if (elapsed >= 1 && done > 0) {
        val speed = done / elapsed
        parts += "${bytes(speed.toLong())}/s"
        val left = ceil((total - done) / speed).toLong()
        if (left >= 1) parts += if (left < 60) "$left s left" else "${ceil(left / 60.0).toLong()} min left"
    } else {
        parts += if (incoming) "From $macName" else "To $macName"
    }
    return parts.joinToString(" · ")
}

/** One file being sent or received: name, percentage, progress bar and details. */
@Composable
fun TransferRow(transfer: Transfer, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val percent = (transfer.fraction * 100).toInt()
    Column(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "${if (transfer.incoming) "Receiving" else "Sending"} ${transfer.name}, $percent percent"
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                if (transfer.incoming) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                tint = FerryColors.secondaryLabel,
                modifier = Modifier.size(18.dp),
            )
            Text(
                transfer.name,
                style = FerryType.subheadline,
                color = FerryColors.label,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f),
            )
            Text("$percent%", style = FerryType.footnote, color = FerryColors.secondaryLabel)
        }
        LinearProgressIndicator(
            progress = { transfer.fraction },
            color = FerryColors.accent,
            trackColor = FerryColors.secondaryButton,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            transfer.describe(context),
            style = FerryType.footnote,
            color = FerryColors.secondaryLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
