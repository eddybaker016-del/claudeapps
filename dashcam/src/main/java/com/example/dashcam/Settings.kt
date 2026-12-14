package com.example.dashcam

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat

/**
 * The three quality levels. Eco records smaller and slower video with the more efficient
 * H.265 codec, so the phone does less work (less battery and heat) and clips take far less space.
 */
enum class Quality(
    val label: String,
    val summary: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    /** Bitrate with H.265 (HEVC), used when the phone can encode it. */
    val hevcBitrate: Int,
    /** Bitrate with H.264, the fallback on phones without an H.265 encoder. */
    val avcBitrate: Int,
    val audioBitrate: Int,
) {
    ECO("Eco", "720p · 24 fps · saves battery and space", 1280, 720, 24, 1_500_000, 2_500_000, 64_000),
    BALANCED("Balanced", "1080p · 30 fps · good everyday quality", 1920, 1080, 30, 5_000_000, 8_000_000, 96_000),
    HIGH("High", "1080p · 30 fps · sharpest picture", 1920, 1080, 30, 12_000_000, 17_000_000, 128_000);

    /** Rough space used per minute, in MB, for one camera. */
    fun mbPerMinute(hevc: Boolean): Int = (((if (hevc) hevcBitrate else avcBitrate) + audioBitrate) * 60L / 8 / 1_000_000).toInt()
}

/** Which camera films. BACK faces the road, FRONT faces you. */
enum class CameraMode(val label: String) {
    BACK("Back"),
    FRONT("Front (face)"),
    DUAL("Both"),
}

enum class Facing(val tag: String) { BACK("back"), FRONT("front") }

data class RecordSettings(
    val mode: CameraMode,
    val quality: Quality,
    val sound: Boolean,
    val loop: Boolean,
    val segmentMinutes: Int,
    val limitGb: Int,
)

object Prefs {
    val SEGMENT_CHOICES = listOf(1, 3, 5, 10)
    val LIMIT_CHOICES = listOf(2, 4, 8, 16, 32)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(ctx: Context): RecordSettings {
        val p = sp(ctx)
        return RecordSettings(
            mode = runCatching { CameraMode.valueOf(p.getString("mode", null)!!) }.getOrDefault(CameraMode.BACK),
            quality = runCatching { Quality.valueOf(p.getString("quality", null)!!) }.getOrDefault(Quality.BALANCED),
            sound = p.getBoolean("sound", true),
            loop = p.getBoolean("loop", true),
            segmentMinutes = p.getInt("segment", 3),
            limitGb = p.getInt("limit", 8),
        )
    }

    fun save(ctx: Context, s: RecordSettings) {
        sp(ctx).edit()
            .putString("mode", s.mode.name)
            .putString("quality", s.quality.name)
            .putBoolean("sound", s.sound)
            .putBoolean("loop", s.loop)
            .putInt("segment", s.segmentMinutes)
            .putInt("limit", s.limitGb)
            .apply()
    }
}

object Codecs {
    /** True when the phone has an H.265 encoder that can handle this size. */
    fun hevcSupported(width: Int, height: Int): Boolean = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder &&
                info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) } &&
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).videoCapabilities
                    ?.isSizeSupported(width, height) == true
        }
    } catch (e: Exception) {
        false
    }
}
