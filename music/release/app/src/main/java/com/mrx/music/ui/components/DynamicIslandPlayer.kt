package com.mrx.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mrx.music.R
import com.mrx.music.data.model.Song
import com.mrx.music.data.settings.AppSettings
import com.mrx.music.playback.AudioOutputStatus
import com.mrx.music.playback.PlaybackPosition
import com.mrx.music.ui.haptics.Haptic
import com.mrx.music.ui.haptics.rememberHaptics
import com.mrx.music.ui.icons.SfIcons
import com.mrx.music.ui.player.PlayerPlayPauseGlyph
import com.mrx.music.ui.player.PlayerSkipGlyph
import com.mrx.music.ui.player.rememberPlayerPlayPauseMotion
import com.mrx.music.ui.player.rememberPlayerSkipMotion
import com.mrx.music.ui.theme.stableStatusBarInsets
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

private val COLLAPSED_HEIGHT = 40.dp
private val COLLAPSED_ART_SIZE = 26.dp
private val EXPANDED_ART_SIZE = 56.dp
private val EXPANDED_MAX_WIDTH = 396.dp
private val COLLAPSED_MIN_WIDTH = 148.dp
private val COLLAPSED_MAX_WIDTH = 204.dp
private val COLLAPSED_ART_RADIUS = 13.dp
private val EXPANDED_ART_RADIUS = 12.dp
private val COLLAPSED_HORIZONTAL_SAFE_MARGIN = 72.dp
private val COLLAPSED_PILL_SHAPE = RoundedCornerShape(percent = 50)
private val EXPANDED_CARD_SHAPE = RoundedCornerShape(28.dp)
private val DISMISS_DRAG_PX = 52f

/**
 * Android-native Dynamic Island-inspired playback hub mounted cleanly inside
 * the top-center safe inset band below [stableStatusBarInsets].
 *
 * Uses [Modifier.liquidGlass] when enabled on Android 12+, falling back to
 * Haze glass or a solid adaptive surface under "Reduce dynamic blur".
 * Position reads stay isolated inside [DynamicIslandProgressBar] so playhead
 * ticks never recompose the outer shell or parent navigation tree.
 */
@Composable
fun DynamicIslandOverlay(
    song: Song?,
    isPlaying: Boolean,
    isLoading: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    hasPrevious: Boolean,
    hasNext: Boolean,
    controlsLocked: Boolean,
    visible: Boolean,
    hazeState: HazeState,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onOpenFullPlayer: () -> Unit,
    onBlockedControl: () -> Unit,
    modifier: Modifier = Modifier,
    autoMixArtwork: (@Composable (String?, Modifier) -> Unit)? = null,
) {
    val enabled by AppSettings.dynamicIsland.collectAsStateWithLifecycle()
    val animationsActive = visible && enabled && song != null
    var expanded by remember(song?.videoId) { mutableStateOf(false) }

    LaunchedEffect(visible) {
        if (!visible && expanded) {
            expanded = false
        }
    }

    BackHandler(enabled = expanded && enabled && song != null) {
        expanded = false
    }

    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = expanded && animationsActive,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(160)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { expanded = false },
                    ),
            )
        }

        AnimatedVisibility(
            visible = animationsActive,
            enter = fadeIn(tween(200)) + scaleIn(
                initialScale = 0.90f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            ),
            exit = fadeOut(tween(150)) + scaleOut(
                targetScale = 0.90f,
                transformOrigin = TransformOrigin(0.5f, 0f),
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(stableStatusBarInsets()),
        ) {
            val activeSong = song ?: return@AnimatedVisibility
            AnimatedContent(
                targetState = expanded,
                transitionSpec = {
                    (fadeIn(tween(220)) + expandVertically(
                        expandFrom = Alignment.Top,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )) togetherWith (fadeOut(tween(150)) + shrinkVertically(
                        shrinkTowards = Alignment.Top,
                        animationSpec = tween(160),
                    ))
                },
                contentAlignment = Alignment.TopCenter,
                label = "dynamicIslandState",
            ) { isExpanded ->
                if (isExpanded) {
                    ExpandedIslandCard(
                        song = activeSong,
                        isPlaying = isPlaying,
                        isLoading = isLoading,
                        position = position,
                        durationMs = durationMs,
                        hasPrevious = hasPrevious,
                        hasNext = hasNext,
                        controlsLocked = controlsLocked,
                        hazeState = hazeState,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        onSeekMs = onSeekMs,
                        onCollapse = { expanded = false },
                        onOpenFullPlayer = {
                            expanded = false
                            onOpenFullPlayer()
                        },
                        onBlockedControl = onBlockedControl,
                        autoMixArtwork = autoMixArtwork,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .height(TopBarContentHeight)
                            .padding(horizontal = COLLAPSED_HORIZONTAL_SAFE_MARGIN),
                        contentAlignment = Alignment.Center,
                    ) {
                        CollapsedIslandPill(
                            song = activeSong,
                            isPlaying = isPlaying,
                            animationsActive = visible,
                            hazeState = hazeState,
                            onExpandCard = { expanded = true },
                            autoMixArtwork = autoMixArtwork,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsedIslandPill(
    song: Song,
    isPlaying: Boolean,
    animationsActive: Boolean,
    hazeState: HazeState,
    onExpandCard: () -> Unit,
    autoMixArtwork: (@Composable (String?, Modifier) -> Unit)?,
) {
    val haptics = rememberHaptics()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val surfaceColors = rememberIslandSurfaceColors()

    Row(
        modifier = Modifier
            .height(COLLAPSED_HEIGHT)
            .widthIn(min = COLLAPSED_MIN_WIDTH, max = COLLAPSED_MAX_WIDTH)
            .islandSurface(
                shape = COLLAPSED_PILL_SHAPE,
                hazeState = hazeState,
                fallbackColor = surfaceColors.container,
            )
            .clickable(
                role = Role.Button,
                onClickLabel = song.title,
                onClick = {
                    haptics.play(Haptic.Select)
                    onExpandCard()
                },
            )
            .padding(start = 7.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(COLLAPSED_ART_SIZE)
                .clip(RoundedCornerShape(COLLAPSED_ART_RADIUS))
                .thumbnailBorder(RoundedCornerShape(COLLAPSED_ART_RADIUS))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            MiniPlayerArtwork(song, autoMixArtwork)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = song.title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = surfaceColors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        DynamicIslandEqualizerBars(
            active = isPlaying && animationsActive && !reduceAnimation,
            tint = if (isPlaying) MaterialTheme.colorScheme.primary else surfaceColors.secondaryContent,
        )
    }
}

@Composable
private fun ExpandedIslandCard(
    song: Song,
    isPlaying: Boolean,
    isLoading: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    hasPrevious: Boolean,
    hasNext: Boolean,
    controlsLocked: Boolean,
    hazeState: HazeState,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onCollapse: () -> Unit,
    onOpenFullPlayer: () -> Unit,
    onBlockedControl: () -> Unit,
    autoMixArtwork: (@Composable (String?, Modifier) -> Unit)?,
) {
    val haptics = rememberHaptics()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val outputStatus by AudioOutputStatus.current.collectAsStateWithLifecycle()
    val surfaceColors = rememberIslandSurfaceColors()
    val playPauseMotion = rememberPlayerPlayPauseMotion(
        isPlaying = isPlaying,
        active = !isLoading,
        reduceMotion = reduceAnimation,
    )
    val prevMotion = rememberPlayerSkipMotion(active = true, reduceMotion = reduceAnimation)
    val nextMotion = rememberPlayerSkipMotion(active = true, reduceMotion = reduceAnimation)

    Column(
        modifier = Modifier
            .padding(top = 6.dp, start = BAR_GUTTER, end = BAR_GUTTER)
            .widthIn(max = EXPANDED_MAX_WIDTH)
            .fillMaxWidth()
            .pointerInput(onCollapse) {
                var dragAccumulated = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulated = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragAccumulated += dragAmount
                        if (dragAccumulated < -DISMISS_DRAG_PX) {
                            dragAccumulated = 0f
                            onCollapse()
                        }
                    },
                )
            }
            .islandSurface(
                shape = EXPANDED_CARD_SHAPE,
                hazeState = hazeState,
                fallbackColor = surfaceColors.container,
                expandedShadow = true,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(EXPANDED_ART_SIZE)
                    .clip(RoundedCornerShape(EXPANDED_ART_RADIUS))
                    .thumbnailBorder(RoundedCornerShape(EXPANDED_ART_RADIUS))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onOpenFullPlayer),
            ) {
                MiniPlayerArtwork(song, autoMixArtwork)
            }
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenFullPlayer),
            ) {
                ExplicitSongTitle(
                    song = song,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = surfaceColors.content,
                    badgeColor = surfaceColors.secondaryContent,
                    fadeOverflow = true,
                )
                Spacer(Modifier.height(2.dp))
                FadingLine(
                    text = song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = surfaceColors.secondaryContent,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = when {
                            outputStatus.isUsb -> SfIcons.Usb
                            outputStatus.bluetoothProfile != null -> SfIcons.Bluetooth
                            else -> SfIcons.SurroundSound
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = DynamicIslandMath.formatRouteSummary(outputStatus),
                        style = MaterialTheme.typography.labelSmall,
                        color = surfaceColors.secondaryContent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = {
                    haptics.play(Haptic.Select)
                    onOpenFullPlayer()
                },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = SfIcons.Fullscreen,
                    contentDescription = stringResource(R.string.dynamic_island_open_player),
                    tint = surfaceColors.secondaryContent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        DynamicIslandProgressBar(
            position = position,
            durationMs = durationMs,
            controlsLocked = controlsLocked,
            contentColor = surfaceColors.secondaryContent,
            onSeekMs = onSeekMs,
            onBlockedControl = onBlockedControl,
        )

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    if (controlsLocked) {
                        onBlockedControl()
                    } else {
                        haptics.play(Haptic.SkipPrevious)
                        prevMotion.onTap()
                        onPrevious()
                    }
                },
                enabled = hasPrevious,
                modifier = Modifier.size(44.dp),
            ) {
                PlayerSkipGlyph(
                    motion = prevMotion,
                    contentDescription = stringResource(R.string.widget_previous),
                    tint = surfaceColors.content.copy(alpha = if (hasPrevious && !controlsLocked) 1f else 0.35f),
                    previous = true,
                    modifier = Modifier.size(24.dp),
                )
            }

            Spacer(Modifier.width(20.dp))

            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(surfaceColors.content.copy(alpha = 0.14f))
                    .clickable(enabled = !isLoading) {
                        haptics.play(if (isPlaying) Haptic.Pause else Haptic.Resume)
                        playPauseMotion.onTap()
                        onPlayPause()
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = surfaceColors.content,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    PlayerPlayPauseGlyph(
                        motion = playPauseMotion,
                        play = Icons.Rounded.PlayArrow,
                        pause = Icons.Rounded.Pause,
                        playPainter = rememberVectorPainter(Icons.Rounded.PlayArrow),
                        pausePainter = rememberVectorPainter(Icons.Rounded.Pause),
                        contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
                        tint = surfaceColors.content,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            Spacer(Modifier.width(20.dp))

            IconButton(
                onClick = {
                    if (controlsLocked) {
                        onBlockedControl()
                    } else {
                        haptics.play(Haptic.SkipNext)
                        nextMotion.onTap()
                        onNext()
                    }
                },
                enabled = hasNext,
                modifier = Modifier.size(44.dp),
            ) {
                PlayerSkipGlyph(
                    motion = nextMotion,
                    contentDescription = stringResource(R.string.widget_next),
                    tint = surfaceColors.content.copy(alpha = if (hasNext && !controlsLocked) 1f else 0.35f),
                    previous = false,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun DynamicIslandProgressBar(
    position: PlaybackPosition,
    durationMs: Long,
    controlsLocked: Boolean,
    contentColor: Color,
    onSeekMs: (Long) -> Unit,
    onBlockedControl: () -> Unit,
) {
    // Isolated snapshot read: only this leaf bar recomposes as positionMs ticks.
    val currentMs = position.positionMs
    val progress = DynamicIslandMath.computeProgress(currentMs, durationMs)
    val lockedState by rememberUpdatedState(controlsLocked)
    val durationState by rememberUpdatedState(durationMs)
    val trackColor = contentColor.copy(alpha = 0.22f)
    val fillColor = MaterialTheme.colorScheme.primary
    val tnumStyle: TextStyle = MaterialTheme.typography.labelSmall.copy(
        fontFeatureSettings = "tnum",
        fontSize = 11.sp,
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (lockedState) {
                            onBlockedControl()
                            return@detectTapGestures
                        }
                        if (size.width > 0 && durationState > 0L) {
                            val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onSeekMs(DynamicIslandMath.seekTargetMs(fraction, durationState))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val density = LocalDensity.current
            val barHeightPx = with(density) { 4.dp.toPx() }
            Canvas(modifier = Modifier.fillMaxWidth().height(4.dp)) {
                val radius = CornerRadius(barHeightPx / 2f, barHeightPx / 2f)
                drawRoundRect(
                    color = trackColor,
                    cornerRadius = radius,
                )
                val fillWidth = (size.width * progress).coerceIn(0f, size.width)
                if (fillWidth > 0f) {
                    drawRoundRect(
                        color = fillColor,
                        size = Size(fillWidth, size.height),
                        cornerRadius = radius,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = DynamicIslandMath.formatTimestamp(currentMs),
                style = tnumStyle,
                color = contentColor,
            )
            Text(
                text = DynamicIslandMath.formatTimestamp(durationMs),
                style = tnumStyle,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun DynamicIslandEqualizerBars(
    active: Boolean,
    tint: Color,
) {
    val phase = if (active) {
        val transition = rememberInfiniteTransition(label = "islandEq")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 680, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "islandEqPhase",
        )
        value
    } else {
        0.35f
    }

    Canvas(modifier = Modifier.size(width = 14.dp, height = 14.dp)) {
        val barWidth = 2.5.dp.toPx()
        val gap = (size.width - barWidth * 3f) / 2f
        val heights = if (active) {
            listOf(
                0.35f + 0.60f * phase,
                0.95f - 0.55f * phase,
                0.50f + 0.45f * (1f - phase),
            )
        } else {
            listOf(0.45f, 0.70f, 0.35f)
        }
        heights.forEachIndexed { index, ratio ->
            val h = size.height * ratio.coerceIn(0.2f, 1f)
            val x = index * (barWidth + gap)
            val y = (size.height - h) / 2f
            drawRoundRect(
                color = tint,
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

private data class IslandSurfaceColors(
    val container: Color,
    val content: Color,
    val secondaryContent: Color,
)

@Composable
private fun rememberIslandSurfaceColors(): IslandSurfaceColors {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported() && !reduceDynamicBlur
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    return if (useGlass) {
        val fg = glassContentColor()
        IslandSurfaceColors(
            container = MaterialTheme.colorScheme.surface,
            content = fg,
            secondaryContent = fg.copy(alpha = 0.70f),
        )
    } else if (isLight) {
        IslandSurfaceColors(
            container = Color(0xFF141418).copy(alpha = 0.92f),
            content = Color.White,
            secondaryContent = Color.White.copy(alpha = 0.72f),
        )
    } else {
        IslandSurfaceColors(
            container = Color(0xFF121216).copy(alpha = 0.90f),
            content = Color.White,
            secondaryContent = Color.White.copy(alpha = 0.70f),
        )
    }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
private fun Modifier.islandSurface(
    shape: RoundedCornerShape,
    hazeState: HazeState,
    fallbackColor: Color,
    expandedShadow: Boolean = false,
): Modifier {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val useLiquidGlass = LocalLiquidGlassEnabled.current && isGlassSupported()
    val edgeColor = Color.White.copy(alpha = 0.14f)
    val shadowModifier = if (expandedShadow) {
        this.shadow(elevation = 16.dp, shape = shape, clip = false)
    } else {
        this
    }

    return when {
        useLiquidGlass && !reduceDynamicBlur ->
            this.liquidGlass(shape = shape)
        reduceDynamicBlur ->
            shadowModifier
                .clip(shape)
                .background(fallbackColor, shape)
                .border(GLASS_EDGE_WIDTH, edgeColor, shape)
        else ->
            shadowModifier
                .clip(shape)
                .optimizedHazeEffect(
                    state = hazeState,
                    style = HazeMaterials.thin(fallbackColor),
                )
                .border(GLASS_EDGE_WIDTH, edgeColor, shape)
    }
}
