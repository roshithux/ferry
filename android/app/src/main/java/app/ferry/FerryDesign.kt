package app.ferry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Ferry's look, from the design in Figma (Araiqa, "Ferry" frame 307:583) and the
 * iOS and iPadOS 27 kit's dark Menu. Every colour and size the screens use lives here; colours come in a dark and a light palette.
 */
/** Every colour Ferry's screens use, in one of two palettes. Read it through [FerryColors]. */
@Immutable
data class FerryPalette(
    val isDark: Boolean,
    val background: Color,
    val label: Color,
    val secondaryLabel: Color,
    /** Row icons, after the design's Icon/droplet stroke. */
    val icon: Color,
    val separator: Color,
    /** The big rounded panel at the top. */
    val panel: Color,
    /** The round toolbar button. */
    val glassButton: Color,
    val glassRim: Color,
    val menu: Color,
    val menuLabel: Color,
    val menuSecondaryLabel: Color,
    val menuRim: Color,
    val menuSeparator: Color,
    val accent: Color,
    val destructive: Color,
    val secondaryButton: Color,
    /** Dialog surfaces, for the Material dialogs. */
    val raised: Color,
    /** The round avatar behind the Mac's computer symbol. */
    val avatar: Color,
)

/** The Figma design (dark, iOS 27 kit dark Menu). */
val DarkPalette = FerryPalette(
    isDark = true,
    background = Color(0xFF211E21),
    label = Color.White,
    secondaryLabel = Color(0x99EBEBF5),
    icon = Color(0xFF827F82),
    separator = Color(0x2BFFFFFF),
    panel = Color(0x33FFFFFF),
    glassButton = Color(0xFF2C2A2C),
    glassRim = Color(0x33FFFFFF),
    menu = Color(0xFF1C1C1E),
    menuLabel = Color(0xFFF5F5F5),
    menuSecondaryLabel = Color(0xFF8A8A8A),
    menuRim = Color(0x59A6A6A6),
    menuSeparator = Color(0x1FFFFFFF),
    accent = Color(0xFF0A84FF),
    destructive = Color(0xFFFF4245),
    secondaryButton = Color(0x26FFFFFF),
    raised = Color(0xFF2C2A2C),
    avatar = Color(0x1CFFFFFF),
)

/** The same design with iOS's light colours (labels, separators, fills, light Menu). */
val LightPalette = FerryPalette(
    isDark = false,
    background = Color.White,
    label = Color.Black,
    secondaryLabel = Color(0x993C3C43),
    icon = Color(0xFF8A878A),
    separator = Color(0x4A3C3C43),
    panel = Color(0x14787880),
    glassButton = Color(0xFFF2F2F7),
    glassRim = Color(0x1F000000),
    menu = Color(0xFFF9F9F9),
    menuLabel = Color(0xFF1C1C1E),
    menuSecondaryLabel = Color(0xFF8A8A8E),
    menuRim = Color(0x1F000000),
    menuSeparator = Color(0x1F000000),
    accent = Color(0xFF007AFF),
    destructive = Color(0xFFFF383C),
    secondaryButton = Color(0x1F787880),
    raised = Color(0xFFF2F2F7),
    avatar = Color(0x14000000),
)

val LocalFerryPalette = staticCompositionLocalOf { DarkPalette }

/** The palette in use: `FerryColors.label`, `FerryColors.panel`, … */
val FerryColors: FerryPalette
    @Composable @ReadOnlyComposable get() = LocalFerryPalette.current

object FerryType {
    val largeTitle = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
    val headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.43).sp)
    val body = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.43).sp)
    val subheadline = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.23).sp)
    val footnote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.08).sp)
    val menuItem = TextStyle(fontSize = 15.sp, lineHeight = 18.sp, letterSpacing = (-0.43).sp)
}

object FerrySpacing {
    val screen = 16.dp
    val panelRadius = 30.dp
    val panelHeight = 340.dp
    val toolbarHeight = 44.dp
    /** Gap between the title bar and the panel below it. */
    val belowToolbar = 24.dp
    /** Gap between the status bar and the large title. */
    val belowStatusBar = 16.dp
    val sectionTop = 24.dp
    val headerHeight = 44.dp
    val rowHeight = 49.dp
    /** Above and below each Recent row's text, so two-line rows have room . */
    val rowPadding = 16.dp
    val menuWidth = 238.dp
    val menuRadius = 34.dp
}

/** Continuous-corner shapes for everything rounded. Buttons that are fully round stay circles/capsules, as on iOS. */
object FerryShapes {
    val panel = SquircleShape(FerrySpacing.panelRadius)
    val menu = SquircleShape(FerrySpacing.menuRadius)
    val menuItem = SquircleShape(12.dp)
    val card = SquircleShape(16.dp)
    val scanFrame = SquircleShape(16.dp)
    val dialog = SquircleShape(28.dp)
}

/** Ferry's colours, following the Appearance choice in the menu (or the phone's setting). Dialogs follow too. */
@Composable
fun FerryTheme(content: @Composable () -> Unit) {
    val choice by Ferry.theme.collectAsState()
    val dark = when (choice) {
        ThemeChoice.Light -> false
        ThemeChoice.Dark -> true
        ThemeChoice.System -> isSystemInDarkTheme()
    }
    val p = if (dark) DarkPalette else LightPalette
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = p.accent,
        onPrimary = Color.White,
        background = p.background,
        onBackground = p.label,
        surface = p.background,
        onSurface = p.label,
        onSurfaceVariant = p.secondaryLabel,
        surfaceContainerHigh = p.raised,
        surfaceContainerHighest = p.raised,
        error = p.destructive,
        outline = p.separator,
        outlineVariant = p.separator,
    )
    CompositionLocalProvider(LocalFerryPalette provides p) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}

/** Large title with a round button on the right, like the kit's "Toolbar - Top - iPhone" (Compact Large). */
@Composable
fun LargeTitleBar(title: String, trailing: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = FerrySpacing.belowStatusBar, bottom = FerrySpacing.belowToolbar)
            .height(FerrySpacing.toolbarHeight)
            .padding(horizontal = FerrySpacing.screen),
        verticalAlignment = Alignment.Top,
    ) {
        Text(title, style = FerryType.largeTitle, color = FerryColors.label, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** 44 dp round glass button with an ellipsis (three dots), which opens Ferry's menu. */
@Composable
fun GlassMenuButton(contentDescription: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(FerryColors.glassButton)
            .border(0.5.dp, FerryColors.glassRim, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        val dots = FerryColors.label
        Canvas(Modifier.size(width = 20.dp, height = 4.dp)) {
            val radius = 2.dp.toPx()
            val gap = (size.width - radius * 2) / 2
            repeat(3) { i -> drawCircle(dots, radius, Offset(radius + gap * i, size.height / 2)) }
        }
    }
}

/** The big rounded panel under the title: the scanner before pairing, the Mac card after. */
@Composable
fun FerryPanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = FerrySpacing.screen)
            .clip(FerryShapes.panel)
            .background(FerryColors.panel),
    ) { content() }
}

// Menu, after the kit's dark "Menu" (Liquid Glass, Regular).

@Composable
fun FerryMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(0.dp, 8.dp),
        shape = FerryShapes.menu,
        containerColor = FerryColors.menu,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(0.5.dp, FerryColors.menuRim),
        modifier = Modifier.width(FerrySpacing.menuWidth).padding(horizontal = 8.dp),
    ) { content() }
}

@Composable
fun FerryMenuItem(
    label: String,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    checked: Boolean? = null,
    onClick: () -> Unit,
) {
    val color = if (destructive) FerryColors.destructive else FerryColors.menuLabel
    Row(
        Modifier
            .fillMaxWidth()
            .clip(FerryShapes.menuItem)
            .then(
                if (checked != null) Modifier.selectable(selected = checked, role = Role.RadioButton, onClick = onClick)
                else Modifier.clickable(role = Role.Button, onClick = onClick)
            )
            .heightIn(min = 40.dp)
            .padding(start = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A menu with a selection keeps a checkmark column, so the labels line up.
        if (checked != null || icon != null) {
            Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                when {
                    checked == true -> Icon(Icons.Filled.Check, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                    icon != null -> Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(19.dp))
                }
            }
        }
        Text(
            label,
            style = FerryType.menuItem,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp, top = 11.dp, bottom = 11.dp),
        )
    }
}

/**
 * A menu item that opens a submenu in place, like the kit's "Menu Items - Submenus":
 * the current value on the right, and a chevron that turns down while it's open.
 */
@Composable
fun FerryMenuSubmenu(label: String, value: String, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(FerryShapes.menuItem)
            .clickable(role = Role.Button, onClickLabel = if (open) "Close $label" else "Open $label", onClick = onToggle)
            .heightIn(min = 40.dp)
            .padding(start = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = FerryType.menuItem,
            color = FerryColors.menuLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp, top = 11.dp, bottom = 11.dp),
        )
        if (!open) Text(value, style = FerryType.menuItem, color = FerryColors.menuSecondaryLabel)
        Icon(
            painterResource(R.drawable.ic_chevron_down),
            contentDescription = null,
            tint = FerryColors.menuLabel,
            modifier = Modifier
                .size(16.dp)
                .rotate(if (open) 0f else -90f),
        )
    }
    if (open) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp)
        ) { content() }
    }
}

/** Small grey title over a group of menu items, like the kit's "Section Title". */
@Composable
fun FerryMenuSectionTitle(title: String) {
    Text(
        title,
        style = FerryType.footnote,
        color = FerryColors.menuSecondaryLabel,
        modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
    )
}

@Composable
fun FerryMenuSeparator() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 9.dp)
            .height(1.dp)
            .background(FerryColors.menuSeparator)
    )
}

// Recent list, after the design's "Filters header" and "Filter row".

@Composable
fun SectionHeaderRow(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(FerrySpacing.headerHeight)
            .clickable(onClickLabel = if (expanded) "Collapse" else "Expand", onClick = onToggle)
            .padding(start = FerrySpacing.screen, end = 27.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = FerryType.headline, color = FerryColors.label, modifier = Modifier.weight(1f))
        Icon(
            painterResource(R.drawable.ic_chevron_down),
            contentDescription = null,
            tint = FerryColors.label,
            modifier = Modifier
                .size(22.dp)
                .rotate(if (expanded) 0f else -90f),
        )
    }
}

/** One Recent item: direction arrow, title, optional detail line, and a divider inset to the text. */
@Composable
fun RecentRow(
    title: String,
    detail: String?,
    incoming: Boolean,
    showDivider: Boolean,
    onClickLabel: String?,
    onClick: (() -> Unit)?,
) {
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = FerrySpacing.rowHeight)
                .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick) else Modifier)
                .padding(start = 22.dp, end = FerrySpacing.screen, top = FerrySpacing.rowPadding, bottom = FerrySpacing.rowPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            DirectionIcon(incoming)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = FerryType.body, color = FerryColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!detail.isNullOrEmpty()) {
                    Text(detail, style = FerryType.footnote, color = FerryColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (showDivider) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 56.dp, end = FerrySpacing.screen)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(FerryColors.separator)
            )
        }
    }
}

/** Fills the design's 16 × 23 row-icon slot with the same stroke: down for received, up for sent. */
@Composable
private fun DirectionIcon(incoming: Boolean) {
    val color = FerryColors.icon
    Canvas(
        Modifier
            .width(16.dp)
            .height(23.dp)
            .semantics { contentDescription = if (incoming) "Received" else "Sent" }
    ) {
        val s = size.width / 16f
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val top = 4f * s
        val bottom = 19f * s
        val mid = 8f * s
        val path = androidx.compose.ui.graphics.Path().apply {
            if (incoming) {
                moveTo(mid, top); lineTo(mid, bottom)
                moveTo(2.5f * s, bottom - 5.5f * s); lineTo(mid, bottom); lineTo(13.5f * s, bottom - 5.5f * s)
            } else {
                moveTo(mid, bottom); lineTo(mid, top)
                moveTo(2.5f * s, top + 5.5f * s); lineTo(mid, top); lineTo(13.5f * s, top + 5.5f * s)
            }
        }
        drawPath(path, color, style = stroke)
    }
}

/** Capsule button: filled accent for the main action, translucent for the second. */
@Composable
fun CapsuleButton(label: String, prominent: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .clip(CircleShape)
            .background(if (prominent) FerryColors.accent else FerryColors.secondaryButton)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = FerryType.headline, color = if (prominent) Color.White else FerryColors.label)
    }
}

/** A short message under the panel. Errors are red text with a warning label, not colour alone. */
@Composable
fun FerryNotice(message: String, isError: Boolean = false, action: Pair<String, () -> Unit>? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FerrySpacing.screen)
            .clip(FerryShapes.card)
            .background(FerryColors.secondaryButton)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (isError) "Couldn't pair" else "Heads up",
            style = FerryType.headline,
            color = if (isError) FerryColors.destructive else FerryColors.label,
        )
        Text(message, style = FerryType.subheadline, color = FerryColors.secondaryLabel)
        action?.let { (label, onClick) ->
            Spacer(Modifier.height(2.dp))
            Text(
                label,
                style = FerryType.headline,
                color = FerryColors.accent,
                modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
            )
        }
    }
}
