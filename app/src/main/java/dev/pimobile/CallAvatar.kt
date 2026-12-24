package dev.pimobile

import android.animation.ValueAnimator
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.Animatable as FloatAnimation
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private enum class AvatarMotion(val size: Float, val opacity: Float, val amplitude: Float, val rhythm: Int) {
    Idle(.76f, .96f, .027f, 1), Hearing(.80f, 1f, .017f, 1),
    Working(.85f, .98f, .035f, 2), Speaking(.94f, 1f, .06f, 8), Muted(.47f, .68f, .016f, 1)
}

private data class AvatarText(val id: String, val role: String, val length: Int)
private fun Chat.latestAvatarText() = rows.lastOrNull()?.let { AvatarText(it.str("id"), it.str("role"), it.str("text").length) }

@Composable
internal fun rememberAvatarPhase() = rememberInfiniteTransition(label = "Respiración del avatar").animateFloat(
    initialValue = 0f, targetValue = (2 * Math.PI).toFloat(),
    animationSpec = infiniteRepeatable(tween(4800, easing = LinearEasing)), label = "Ciclo del avatar"
)

/** Drawn above the messages and below the header and controls. No pointer handlers. */
@Composable
internal fun CallAvatarLayer(vm: Chat, call: VoiceCall, avatar: CallAvatar, header: Dp, footer: Dp, modifier: Modifier) {
    if (avatar == ChatOnlyAvatar) return
    val motion = when {
        !call.muted && call.hearing -> AvatarMotion.Hearing
        call.speaking -> AvatarMotion.Speaking
        call.muted -> AvatarMotion.Muted
        call.processing || call.preparing || call.filtering || vm.busy -> AvatarMotion.Working
        else -> AvatarMotion.Idle
    }
    val level = if (motion == AvatarMotion.Hearing) sqrt(call.level.coerceIn(0f, 1f)) else 0f
    val base by animateFloatAsState(motion.size + .24f * level, spring(stiffness = Spring.StiffnessMediumLow), label = "Tamaño del avatar")
    val opacity by animateFloatAsState(motion.opacity, label = "Opacidad del avatar")
    val shade by animateFloatAsState(if (motion == AvatarMotion.Muted) .55f else 1f, label = "Sombreado del chat")
    val phase by rememberAvatarPhase()
    val textPulse = remember(call) { FloatAnimation(0f) }
    LaunchedEffect(vm, call) {
        var previous = vm.latestAvatarText()
        snapshotFlow { vm.latestAvatarText() }.filter { next ->
            val fresh = next != null && next.length > 0 && when (next.role) {
                "user" -> next.id != previous?.id
                "assistant" -> next.id != previous?.id || next.length > (previous?.length ?: 0)
                else -> false
            }
            previous = next
            fresh
        }.collectLatest {
            textPulse.snapTo(.09f)
            textPulse.animateTo(0f, tween(560))
        }
    }
    val background = Bg
    BoxWithConstraints(modifier) {
        val diameter = minOf(210.dp, maxWidth * .53f, (maxHeight - header - footer) * .76f)
        if (diameter >= 24.dp) Box(Modifier.matchParentSize().drawWithCache {
            // Center on the avatar, but paint before padding so the falloff isn't cut at the controls.
            val focus = Offset(size.width / 2f, (size.height + (header - footer).toPx()) / 2f)
            val shadow = Brush.radialGradient(
                0f to background.copy(alpha = .80f), .34f to background.copy(alpha = .73f),
                .56f to background.copy(alpha = .44f), .80f to background.copy(alpha = .12f), 1f to background.copy(alpha = 0f),
                center = focus, radius = diameter.toPx() * 1.2f
            )
            onDrawBehind { drawRect(shadow, alpha = shade) }
        }.padding(top = header, bottom = footer), contentAlignment = Alignment.Center) {
            CallAvatarArt(avatar, Modifier.size(diameter).graphicsLayer {
                val wave = sin(phase * motion.rhythm) * motion.amplitude
                val boost = if (motion == AvatarMotion.Muted) 0f else textPulse.value
                scaleX = base + wave + boost
                scaleY = base + wave * 1.16f + boost
                alpha = opacity
            }.semantics { contentDescription = "Avatar de llamada: ${avatar.name}" }, animate = true)
        }
    }
}

@Composable
internal fun CallAvatarArt(avatar: CallAvatar, modifier: Modifier, animate: Boolean) {
    Box(modifier, contentAlignment = Alignment.Center) {
        val gif = avatar.gif
        when {
            avatar.art != 0 -> Image(painterResource(avatar.art), null, Modifier.matchParentSize())
            gif != null -> {
                val context = LocalContext.current.applicationContext
                val play = animate && ValueAnimator.areAnimatorsEnabled()
                key(gif, play) {
                    val art by produceState<AvatarGifImage?>(null, context, animate) {
                        value = try {
                            withContext(Dispatchers.IO) { loadAvatarGif(context, gif, if (animate) 512 else 144, play) }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    }
                    val image = art
                    if (image == null) Icon(icons.Image, null, Modifier.fillMaxSize(.38f), tint = Muted)
                    else GifArtwork(image, Modifier.matchParentSize(), crop = avatar.crop, play = play)
                }
            }
            else -> Icon(icons.VisibilityOff, null, Modifier.fillMaxSize(.40f), tint = Muted)
        }
    }
}

@Composable
internal fun GifArtwork(image: AvatarGifImage, modifier: Modifier, crop: AvatarCrop?, play: Boolean) {
    val drawable = image.drawable
    val frame = remember(drawable) { mutableIntStateOf(0) }
    if (play && drawable is Animatable) DisposableEffect(drawable) {
        val main = Handler(Looper.getMainLooper())
        drawable.callback = object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) { frame.intValue++ }
            override fun scheduleDrawable(who: Drawable, what: Runnable, at: Long) {
                main.removeCallbacks(what, who)
                main.postAtTime(what, who, at)
            }
            override fun unscheduleDrawable(who: Drawable, what: Runnable) { main.removeCallbacks(what, who) }
        }
        drawable.start()
        onDispose {
            drawable.stop()
            drawable.callback = null
            main.removeCallbacksAndMessages(drawable)
        }
    }
    val clipped = if (crop == null) modifier else modifier.clip(CircleShape)
    Spacer(clipped.drawWithCache {
        if (crop == null) {
            val factor = minOf(size.width / drawable.intrinsicWidth, size.height / drawable.intrinsicHeight)
            val w = drawable.intrinsicWidth * factor
            val h = drawable.intrinsicHeight * factor
            drawable.setBounds(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt(),
                ((size.width + w) / 2).roundToInt(), ((size.height + h) / 2).roundToInt())
        } else {
            val (left, top, width, height) = crop.frame(image.aspect)
            val side = minOf(size.width, size.height)
            val x = (size.width - side) / 2
            val y = (size.height - side) / 2
            drawable.setBounds((x + left * side).roundToInt(), (y + top * side).roundToInt(),
                (x + (left + width) * side).roundToInt(), (y + (top + height) * side).roundToInt())
        }
        onDrawBehind {
            frame.intValue // Observe drawable invalidations in draw, not in composition.
            drawIntoCanvas { drawable.draw(it.nativeCanvas) }
        }
    })
}
