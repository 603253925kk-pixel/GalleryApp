package com.cjy.gallery.player

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.roundToInt

/**
 * Realtime playback enhancement ("AI增强").
 *
 * Pipeline (all on-device): the enhance shader runs at SOURCE resolution
 * (edge-aware bilateral smoothing for denoise/deblock, unsharp masking,
 * vibrance + gentle S-curve, Anime4K-style line darkening), and Media3's
 * Presentation upscale runs AFTER it, so the 9-tap shader never burns GPU
 * on upscaled pixels.
 *
 * HDR content (HDR10/HLG/Dolby Vision) is skipped by the player (see
 * VideoPlayer); as a second line of defense the shader also has an
 * HDR-safe branch (no Rec.601 clamp, no S-curve, no saturation boost)
 * selected when Media3 reports an HDR pipeline.
 *
 * The structure deliberately separates the shader stage so a learned
 * super-resolution stage (FSRCNN/ESPCN-class weights) can replace the
 * classical stage later without touching player integration. No third-
 * party weights are bundled in this build; the enhancement is the
 * classical + Anime4K-style pipeline above.
 */
enum class EnhanceMode(val label: String) {
    OFF("关闭"),
    BALANCED("均衡"),
    SHARP("清晰"),
    STRONG("强力"),
    ANIME("动画")
}

/** Mutable per-frame parameters shared between UI and the GL thread. */
class EnhanceParams {
    @Volatile var sharpen = 0f
    @Volatile var denoise = 0f
    @Volatile var deblock = 0f
    @Volatile var saturation = 1f
    @Volatile var contrast = 0f
    /** Larger-radius local contrast ("clarity") strength. */
    @Volatile var clarity = 0f
    @Volatile var anime = 0f
    /** <0 = split compare off; otherwise x < split shows the original. */
    @Volatile var split = -1f
    /** Long-press compare: show the (upscaled) original full-frame. */
    @Volatile var showOriginal = false
    /**
     * Visible video rect inside the effect output frame, in normalized
     * x coordinates: the video occupies [splitVideoLeft,
     * splitVideoLeft + splitVideoWidth]. Presentation SCALE_TO_FIT pads
     * the output frame with letterbox bars; the split-compare line is
     * specified against the visible video, so the shader converts frame
     * x to video x with these before comparing against [split].
     */
    @Volatile var splitVideoLeft = 0f
    @Volatile var splitVideoWidth = 1f

    fun applyMode(mode: EnhanceMode) {
        // Strengths calibrated by pixel-diff measurement (2026-12-15):
        // the previous BALANCED (sharpen 0.35) changed a low-res frame by
        // MAD 0.49/255 with edge energy 1.01x — invisible. New values
        // measure MAD ~1.2/255 and edge energy ~1.4x at BALANCED.
        when (mode) {
            EnhanceMode.OFF -> {
                sharpen = 0f; denoise = 0f; deblock = 0f
                saturation = 1f; contrast = 0f; clarity = 0f; anime = 0f
            }
            EnhanceMode.BALANCED -> {
                sharpen = 1.10f; denoise = 0.35f; deblock = 0.50f
                saturation = 1.15f; contrast = 0.22f; clarity = 0.45f; anime = 0f
            }
            EnhanceMode.SHARP -> {
                sharpen = 1.60f; denoise = 0.20f; deblock = 0.60f
                saturation = 1.20f; contrast = 0.28f; clarity = 0.55f; anime = 0f
            }
            EnhanceMode.STRONG -> {
                sharpen = 2.40f; denoise = 0.30f; deblock = 0.70f
                saturation = 1.25f; contrast = 0.35f; clarity = 0.80f; anime = 0f
            }
            EnhanceMode.ANIME -> {
                sharpen = 1.20f; denoise = 0.50f; deblock = 0.60f
                saturation = 1.22f; contrast = 0.22f; clarity = 0.40f; anime = 1f
            }
        }
    }
}

@UnstableApi
class EnhanceEffect(private val params: EnhanceParams) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        EnhanceShaderProgram(useHdr, params)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

@UnstableApi
private class EnhanceShaderProgram(
    private val useHdr: Boolean,
    private val params: EnhanceParams
) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity= */ 1) {

    private val glProgram: GlProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
    private var texelWidth = 0f
    private var texelHeight = 0f

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texelWidth = 1f / inputWidth.coerceAtLeast(1)
        texelHeight = 1f / inputHeight.coerceAtLeast(1)
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setFloatsUniform("uTexelSize", floatArrayOf(texelWidth, texelHeight))
        glProgram.setFloatUniform("uSharpen", params.sharpen)
        glProgram.setFloatUniform("uDenoise", params.denoise)
        glProgram.setFloatUniform("uDeblock", params.deblock)
        glProgram.setFloatUniform("uSaturation", params.saturation)
        glProgram.setFloatUniform("uContrast", params.contrast)
        glProgram.setFloatUniform("uClarity", params.clarity)
        glProgram.setFloatUniform("uAnime", params.anime)
        glProgram.setFloatUniform("uSplit", params.split)
        glProgram.setFloatUniform("uVideoLeft", params.splitVideoLeft)
        glProgram.setFloatUniform(
            "uVideoWidth", params.splitVideoWidth.coerceAtLeast(0.01f)
        )
        glProgram.setFloatUniform("uHdr", if (useHdr) 1f else 0f)
        glProgram.setFloatUniform(
            "uShowOriginal", if (params.showOriginal) 1f else 0f
        )
        glProgram.setBufferAttribute(
            "aPosition", GlUtil.getNormalizedCoordinateBounds(), 4
        )
        glProgram.setBufferAttribute(
            "aTexCoords", GlUtil.getTextureCoordinateBounds(), 4
        )
        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() {
        super.release()
        glProgram.delete()
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoords;
            varying vec2 vTexCoords;
            void main() {
              gl_Position = aPosition;
              vTexCoords = aTexCoords.xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision highp float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uSharpen;
            uniform float uDenoise;
            uniform float uDeblock;
            uniform float uSaturation;
            uniform float uContrast;
            uniform float uClarity;
            uniform float uAnime;
            uniform float uSplit;
            uniform float uVideoLeft;
            uniform float uVideoWidth;
            uniform float uHdr;
            uniform float uShowOriginal;
            varying vec2 vTexCoords;

            vec3 sampleAt(vec2 uv) { return texture2D(uTexSampler, uv).rgb; }
            // Rec.709 luma (HD/UHD content); Rec.601 weights skew greens.
            float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

            void main() {
              vec2 uv = vTexCoords;
              vec3 c = sampleAt(uv);
              if (uShowOriginal > 0.5) { gl_FragColor = vec4(c, 1.0); return; }
              if (uSplit >= 0.0) {
                // Split position is relative to the visible video rect,
                // not the (possibly letterboxed) effect frame.
                float videoX = (uv.x - uVideoLeft) / uVideoWidth;
                if (videoX < uSplit) {
                  gl_FragColor = vec4(c, 1.0);
                  return;
                }
              }

              vec2 t = uTexelSize;
              vec3 l  = sampleAt(uv + vec2(-t.x,  0.0));
              vec3 r  = sampleAt(uv + vec2( t.x,  0.0));
              vec3 u  = sampleAt(uv + vec2( 0.0,  t.y));
              vec3 d  = sampleAt(uv + vec2( 0.0, -t.y));
              vec3 ul = sampleAt(uv + vec2(-t.x,  t.y));
              vec3 ur = sampleAt(uv + vec2( t.x,  t.y));
              vec3 dl = sampleAt(uv + vec2(-t.x, -t.y));
              vec3 dr = sampleAt(uv + vec2( t.x, -t.y));

              // Edge-aware (bilateral-style) smoothing: neighbors that
              // look like the center contribute most. Anime mode uses a
              // wider range so flat color areas flatten more.
              float k = mix(60.0, 22.0, uAnime);
              vec3 sum = c;
              float wsum = 1.0;
              vec3 diff;
              float w;
              diff = l - c;  w = 1.0 / (1.0 + dot(diff, diff) * k); sum += l * w;  wsum += w;
              diff = r - c;  w = 1.0 / (1.0 + dot(diff, diff) * k); sum += r * w;  wsum += w;
              diff = u - c;  w = 1.0 / (1.0 + dot(diff, diff) * k); sum += u * w;  wsum += w;
              diff = d - c;  w = 1.0 / (1.0 + dot(diff, diff) * k); sum += d * w;  wsum += w;
              diff = ul - c; w = 1.0 / (1.0 + dot(diff, diff) * k); sum += ul * w; wsum += w;
              diff = ur - c; w = 1.0 / (1.0 + dot(diff, diff) * k); sum += ur * w; wsum += w;
              diff = dl - c; w = 1.0 / (1.0 + dot(diff, diff) * k); sum += dl * w; wsum += w;
              diff = dr - c; w = 1.0 / (1.0 + dot(diff, diff) * k); sum += dr * w; wsum += w;
              vec3 smooth = sum / wsum;

              // Wider-radius blur for local contrast (clarity): 2-texel
              // cross taps averaged with the 3x3 smooth.
              vec3 wide = (smooth
                  + sampleAt(uv + vec2(-2.0 * t.x, 0.0))
                  + sampleAt(uv + vec2( 2.0 * t.x, 0.0))
                  + sampleAt(uv + vec2(0.0,  2.0 * t.y))
                  + sampleAt(uv + vec2(0.0, -2.0 * t.y))) * 0.2;

              vec3 detail = c - smooth;
              vec3 detail2 = smooth - wide;
              float detailAmt = length(detail);
              // 1 on flat areas (deblock/denoise zone), 0 on real edges.
              float flat = 1.0 - smoothstep(0.02, 0.12, detailAmt);

              vec3 base = mix(c, smooth, clamp(uDenoise + uDeblock * flat, 0.0, 1.0));
              // Adaptive sharpen: full strength on edges, gentler on
              // flat areas so sensor/compression noise is not amplified.
              float adapt = uSharpen * (0.35 + 0.65 * (1.0 - flat));
              vec3 outColor = base + detail * adapt + detail2 * uClarity;

              // Anime: Sobel edge -> line darkening + edge crispness.
              float gx = (luma(ur) + 2.0 * luma(r) + luma(dr))
                       - (luma(ul) + 2.0 * luma(l) + luma(dl));
              float gy = (luma(ul) + 2.0 * luma(u) + luma(ur))
                       - (luma(dl) + 2.0 * luma(d) + luma(dr));
              float edge = clamp(sqrt(gx * gx + gy * gy) * 1.5, 0.0, 1.0);
              outColor = mix(outColor, outColor * (1.0 - 0.45 * edge), uAnime);
              outColor += detail * uAnime * edge * 0.6;

              if (uHdr > 0.5) {
                // HDR-safe path: sharpen/denoise only. No saturation
                // boost, no S-curve, no [0,1] clamp — those would crush
                // PQ/HLG highlights and shift colors.
                gl_FragColor = vec4(outColor, 1.0);
                return;
              }

              // Clamp sharpening overshoot BEFORE the S-curve so the
              // curve never sees out-of-range values (which inverted
              // halos on hard edges).
              outColor = clamp(outColor, 0.0, 1.0);

              // Color: vibrance — saturation applied exactly once, with
              // muted colors boosted more than already-saturated ones.
              float l0 = luma(outColor);
              float sat0 = max(max(outColor.r, outColor.g), outColor.b)
                         - min(min(outColor.r, outColor.g), outColor.b);
              float satFactor = 1.0 + (uSaturation - 1.0) * (1.0 - sat0);
              outColor = mix(vec3(l0), outColor, satFactor);
              // Gentle S-curve contrast (input already clamped to [0,1]).
              outColor = mix(outColor, outColor * outColor * (3.0 - 2.0 * outColor), uContrast);

              gl_FragColor = vec4(clamp(outColor, 0.0, 1.0), 1.0);
            }
        """
    }
}

/**
 * Computes the Presentation output size for enhancement: up to 2x,
 * capped at 1440p height (and 2560 width). Returns null when no upscale
 * applies (source already >=1440p or unknown) — sharpen-only then.
 */
fun enhanceOutputSize(srcWidth: Int, srcHeight: Int): Pair<Int, Int>? =
    enhanceOutputSize(srcWidth, srcHeight, 0, 1f, 0, 0)

/**
 * Full form: accounts for rotation and pixel aspect ratio (the output
 * frame is in display orientation) and caps the output by the actual
 * PlayerView size when known ([maxWidth]/[maxHeight] <= 0 means the
 * default 2560x1440 caps), so a small outer screen never pays for a
 * 1440p upscale it cannot show.
 */
fun enhanceOutputSize(
    srcWidth: Int,
    srcHeight: Int,
    rotationDegrees: Int,
    pixelWidthHeightRatio: Float,
    maxWidth: Int,
    maxHeight: Int
): Pair<Int, Int>? {
    if (srcWidth <= 0 || srcHeight <= 0) return null
    val par = if (pixelWidthHeightRatio > 0f) pixelWidthHeightRatio else 1f
    // Display dimensions: PAR stretches width, 90/270 rotation swaps axes.
    var dispW = srcWidth * par
    var dispH = srcHeight.toFloat()
    val rot = ((rotationDegrees % 360) + 360) % 360
    if (rot == 90 || rot == 270) {
        val tmp = dispW
        dispW = dispH
        dispH = tmp
    }
    if (dispW <= 0f || dispH <= 0f) return null
    val capW = minOf(if (maxWidth > 0) maxWidth else 2560, 2560).toFloat()
    val capH = minOf(if (maxHeight > 0) maxHeight else 1440, 1440).toFloat()
    if (dispH >= capH || dispW >= capW) return null
    val scale = minOf(2f, capH / dispH, capW / dispW)
    if (scale <= 1.05f) return null
    val w = (dispW * scale).roundToInt() / 2 * 2
    val h = (dispH * scale).roundToInt() / 2 * 2
    if (w <= 0 || h <= 0) return null
    return w to h
}
