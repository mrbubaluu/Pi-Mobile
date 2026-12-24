package dev.pimobile

import kotlin.math.max

internal const val MaxAvatarZoom = 4f

/** The center in source-image coordinates, and zoom relative to a square that the GIF covers. */
internal data class AvatarCrop(val zoom: Float = 1f, val x: Float = .5f, val y: Float = .5f) {
    internal data class Frame(val left: Float, val top: Float, val width: Float, val height: Float)

    fun constrained(aspect: Float): AvatarCrop {
        val scale = (zoom.takeIf { it.isFinite() } ?: 1f).coerceIn(1f, MaxAvatarZoom)
        val halfWidth = .5f / (max(1f, aspect) * scale)
        val halfHeight = .5f / (max(1f, 1f / aspect) * scale)
        return AvatarCrop(scale,
            (x.takeIf { it.isFinite() } ?: .5f).coerceIn(halfWidth, 1f - halfWidth),
            (y.takeIf { it.isFinite() } ?: .5f).coerceIn(halfHeight, 1f - halfHeight))
    }

    fun frame(aspect: Float): Frame {
        val crop = constrained(aspect)
        val width = max(1f, aspect) * crop.zoom
        val height = max(1f, 1f / aspect) * crop.zoom
        return Frame(.5f - crop.x * width, .5f - crop.y * height, width, height)
    }

    /** Positions and drag distances are expressed in units of the square preview side. */
    fun transform(aspect: Float, zoomFactor: Float, focusX: Float, focusY: Float, dx: Float, dy: Float): AvatarCrop {
        val current = constrained(aspect)
        val before = current.frame(aspect)
        val next = current.copy(zoom = current.zoom * zoomFactor).constrained(aspect)
        val after = next.frame(aspect)
        return next.copy(
            x = current.x + (focusX - .5f) / before.width - (focusX - .5f + dx) / after.width,
            y = current.y + (focusY - .5f) / before.height - (focusY - .5f + dy) / after.height
        ).constrained(aspect)
    }
}
