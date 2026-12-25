package com.cadence.music.ui.theme

import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Central crisp Apple Music-inspired spring motion specifications and GPU-efficient
 * frosted glass / backdrop primitives engineered for steady 60/120Hz frame pacing.
 *
 * CRITICAL RULES:
 * 1. `RenderEffect` blur (`artworkBackdropBlur`) is ONLY applied to low-resolution
 *    (e.g., 128x128) dedicated BACKGROUND artwork layers — NEVER to foreground chrome.
 * 2. Animated reads happen strictly inside `graphicsLayer { }`, `offset { }`, or
 *    `Canvas { }` / `drawWithCache { }` so animations bypass Composition completely.
 */
object MotionTokens {
    // ── Curves ──
    val StandardEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val ExitEaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    // ── Duration Bands ──
    const val MicroDurationMs = 140
    const val ContentSwapDurationMs = 220
    const val ContentExitDurationMs = 160
    const val TransitionDurationMs = 280
    const val TransitionExitDurationMs = 210
    const val AmbientTintDurationMs = 520

    // ── Tactile Springs ──
    val SnappySpring = spring<Float>(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessMedium
    )

    val SmoothLayoutSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    val SettleSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    val SettleSpringIntOffset = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    // ── Existing Aliases (preserved for full backward compatibility) ──
    val AppleSpringSnappy = spring<Float>(
        dampingRatio = 0.72f,
        stiffness = Spring.StiffnessMedium
    )

    val AppleSpringFluid = SmoothLayoutSpring

    val AppleSpringGentle = SmoothLayoutSpring

    val AppleSpringIntOffset = SettleSpringIntOffset

    val AppleSpringColorBouncy = spring<Float>(
        dampingRatio = 0.58f,
        stiffness = Spring.StiffnessMedium
    )

    fun enterTweenFloat(reducedMotion: Boolean, durationMs: Int = ContentSwapDurationMs) =
        if (reducedMotion) snap<Float>() else tween<Float>(durationMs, easing = StandardEaseOut)

    fun exitTweenFloat(reducedMotion: Boolean, durationMs: Int = ContentExitDurationMs) =
        if (reducedMotion) snap<Float>() else tween<Float>(durationMs, easing = ExitEaseIn)

    fun enterTweenIntOffset(reducedMotion: Boolean, durationMs: Int = TransitionDurationMs) =
        if (reducedMotion) snap<IntOffset>() else tween<IntOffset>(durationMs, easing = StandardEaseOut)

    fun exitTweenIntOffset(reducedMotion: Boolean, durationMs: Int = TransitionExitDurationMs) =
        if (reducedMotion) snap<IntOffset>() else tween<IntOffset>(durationMs, easing = ExitEaseIn)
}

val LocalAnimatorDurationScale = compositionLocalOf<Float?> { null }
val LocalIsAppResumed = compositionLocalOf<Boolean?> { null }

private val RestBarHeights = floatArrayOf(0.28f, 0.44f, 0.28f)

/**
 * Installs a single root ContentObserver and LifecycleEventObserver so child rows
 * read motion scale and foreground status without registering per-row observers.
 */
@Composable
fun ProvideCadenceMotionLocals(content: @Composable () -> Unit) {
    val animatorScale = observeAnimatorDurationScale()
    val isResumed = observeIsAppResumed()
    CompositionLocalProvider(
        LocalAnimatorDurationScale provides animatorScale,
        LocalIsAppResumed provides isResumed,
        content = content
    )
}

@Composable
private fun observeAnimatorDurationScale(): Float {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    fun readScale(): Float = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
    }.getOrDefault(1f).coerceAtLeast(0f)

    var scale by remember(context) { mutableFloatStateOf(readScale()) }

    DisposableEffect(context, lifecycleOwner) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                scale = readScale()
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        if (uri != null) {
            runCatching { resolver.registerContentObserver(uri, false, observer) }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scale = readScale()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            runCatching { resolver.unregisterContentObserver(observer) }
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
        }
    }
    return scale
}

/**
 * Reads system `ANIMATOR_DURATION_SCALE` from [LocalAnimatorDurationScale] when provided
 * by [ProvideCadenceMotionLocals], falling back to a local observer otherwise.
 */
@Composable
fun rememberAnimatorDurationScale(): Float =
    LocalAnimatorDurationScale.current ?: observeAnimatorDurationScale()

@Composable
fun rememberIsReducedMotion(): Boolean = rememberAnimatorDurationScale() <= 0f

@Composable
private fun observeIsAppResumed(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            isResumed = when (event) {
                Lifecycle.Event.ON_RESUME -> true
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> false
                else -> lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return isResumed
}

/**
 * Tracks whether the host Lifecycle is currently RESUMED so infinite animations
 * (breathing mesh gradient, live equalizer bars) automatically pause in background.
 */
@Composable
fun rememberIsAppResumed(): Boolean =
    LocalIsAppResumed.current ?: observeIsAppResumed()

/**
 * Zero-recomposition tactile spring press-scale.
 * Requires the exact [MutableInteractionSource] shared with the element's `.clickable()`
 * or `.combinedClickable()` so presses always animate reliably.
 * Reads `.value` strictly inside `graphicsLayer { }` and checks `MotionDurationScale`
 * inside the coroutine context (never dividing by `0f`).
 */
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val isReducedMotion = rememberIsReducedMotion()
    val scaleAnim = remember { Animatable(1f) }
    LaunchedEffect(isPressed, pressedScale, isReducedMotion) {
        val target = if (isPressed) pressedScale else 1f
        val ctxScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (isReducedMotion || ctxScale <= 0f) {
            scaleAnim.snapTo(target)
        } else {
            scaleAnim.animateTo(
                targetValue = target,
                animationSpec = MotionTokens.SnappySpring
            )
        }
    }
    this.graphicsLayer {
        val s = scaleAnim.value
        scaleX = s
        scaleY = s
    }
}

/**
 * Backward-compatible alias delegating to [pressScale].
 */
fun Modifier.applePressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = pressScale(interactionSource = interactionSource, pressedScale = pressedScale)

/**
 * Apply GPU-accelerated `RenderEffect` blur (Android 12+) strictly to a
 * dedicated low-res (128x128) BACKGROUND artwork layer beneath crisp text and icons.
 */
fun Modifier.artworkBackdropBlur(radiusDp: Dp = 42.dp): Modifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        composed {
            val density = LocalDensity.current
            val radiusPx = with(density) { radiusDp.toPx().coerceAtLeast(1f) }
            val cachedEffect = remember(radiusPx) {
                android.graphics.RenderEffect.createBlurEffect(
                    radiusPx,
                    radiusPx,
                    android.graphics.Shader.TileMode.CLAMP
                ).asComposeRenderEffect()
            }
            this.graphicsLayer {
                renderEffect = cachedEffect
            }
        }
    } else {
        this
    }

/**
 * Frosted glass styling for floating chrome WITHOUT blurring foreground text/icons.
 * Uses layered translucent scrims + crisp `0.5.dp` inner glass hairline border.
 */
fun Modifier.glassChromeSurface(
    shape: Shape = RoundedCornerShape(16.dp),
    topColor: Color,
    bottomColor: Color,
    borderColor: Color
): Modifier = this
    .clip(shape)
    .background(Brush.verticalGradient(listOf(topColor, bottomColor)))
    .border(width = 0.5.dp, color = borderColor, shape = shape)

/**
 * Compact sticky frosted header bar that smoothly fades in as a `34.sp` large title
 * scrolls out of view. Reads [collapseFraction] lazily inside `graphicsLayer { }`
 * so scrolling never forces recomposition of the parent list screen.
 */
@Composable
fun CollapsingStickyHeader(
    title: String,
    collapseFraction: () -> Float,
    modifier: Modifier = Modifier,
    trailingContent: @Composable (() -> Unit)? = null
) {
    val extras = LocalCadenceColors.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = collapseFraction().coerceIn(0f, 1f)
            }
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        extras.glassSurface.copy(alpha = 0.96f),
                        extras.glassSurface.copy(alpha = 0.90f)
                    )
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 20.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp
                ),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer {
                        val a = collapseFraction().coerceIn(0f, 1f)
                        translationY = (1f - a) * 10f
                    }
            )
            if (trailingContent != null) {
                Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                    trailingContent()
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .graphicsLayer {
                    alpha = collapseFraction().coerceIn(0f, 1f)
                },
            thickness = 0.5.dp,
            color = extras.hairline
        )
    }
}

/**
 * Convenience overload for static/non-lambda callers.
 */
@Composable
fun CollapsingStickyHeader(
    title: String,
    collapseFraction: Float,
    modifier: Modifier = Modifier,
    trailingContent: @Composable (() -> Unit)? = null
) {
    CollapsingStickyHeader(
        title = title,
        collapseFraction = { collapseFraction },
        modifier = modifier,
        trailingContent = trailingContent
    )
}

/**
 * Animated 3-bar Apple Music-style live equalizer overlay for currently playing artwork.
 * Automatically stops ticking its `InfiniteTransition` when playback is paused OR the
 * app is backgrounded, and reads animated values strictly inside the `Canvas` draw phase.
 */
@Composable
fun LiveEqualizerBars(
    isPlaying: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val isResumed = rememberIsAppResumed()
    val isReducedMotion = rememberIsReducedMotion()
    val shouldAnimate = isPlaying && isResumed && !isReducedMotion

    if (!shouldAnimate) {
        Canvas(modifier = modifier) {
            val barCount = 3
            val gap = size.width * 0.16f
            val barWidth = (size.width - gap * (barCount - 1)) / barCount
            val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
            for (index in 0 until barCount) {
                val h = (size.height * RestBarHeights[index]).coerceAtLeast(barWidth)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(index * (barWidth + gap), size.height - h),
                    size = Size(barWidth, h),
                    cornerRadius = radius
                )
            }
        }
        return
    }

    val transition = rememberInfiniteTransition(label = "eq_bars")
    val p1State = transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.98f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 480, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_1"
    )
    val p2State = transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 610, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_2"
    )
    val p3State = transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 540, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_3"
    )

    Canvas(modifier = modifier) {
        val barCount = 3
        val gap = size.width * 0.16f
        val barWidth = (size.width - gap * (barCount - 1)) / barCount
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        // Read animation State values strictly in the draw phase — zero recomposition!
        val f0 = p1State.value
        val f1 = p2State.value
        val f2 = p3State.value
        drawRoundRect(
            color = color,
            topLeft = Offset(0f, size.height - (size.height * f0).coerceAtLeast(barWidth)),
            size = Size(barWidth, (size.height * f0).coerceAtLeast(barWidth)),
            cornerRadius = radius
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(barWidth + gap, size.height - (size.height * f1).coerceAtLeast(barWidth)),
            size = Size(barWidth, (size.height * f1).coerceAtLeast(barWidth)),
            cornerRadius = radius
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(2 * (barWidth + gap), size.height - (size.height * f2).coerceAtLeast(barWidth)),
            size = Size(barWidth, (size.height * f2).coerceAtLeast(barWidth)),
            cornerRadius = radius
        )
    }
}
