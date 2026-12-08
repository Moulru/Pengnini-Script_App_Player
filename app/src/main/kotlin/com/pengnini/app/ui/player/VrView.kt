package com.pengnini.app.ui.player

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.view.Surface
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import com.pengnini.app.R
import com.pengnini.app.playback.PlayItem
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** VR 영상 투영 방식. [cover]는 원본이 담은 시야각(라디안), [stereo] 0=단일 1=좌우 2=상하. */
enum class VrMode(val key: String, @StringRes val label: Int, val fisheye: Boolean, val cover: Float, val stereo: Int) {
    OFF("off", R.string.vr_off, false, 0f, 0),
    E180_SBS("180_sbs", R.string.vr_180_sbs, false, PI.toFloat(), 1),
    E180_TB("180_tb", R.string.vr_180_tb, false, PI.toFloat(), 2),
    E360("360", R.string.vr_360, false, (2 * PI).toFloat(), 0),
    E360_TB("360_tb", R.string.vr_360_tb, false, (2 * PI).toFloat(), 2),
    E360_SBS("360_sbs", R.string.vr_360_sbs, false, (2 * PI).toFloat(), 1),
    F190_SBS("f190_sbs", R.string.vr_fisheye190, true, (190 * PI / 180).toFloat(), 1),
    F200_SBS("f200_sbs", R.string.vr_fisheye200, true, (200 * PI / 180).toFloat(), 1),
    ;

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key }
    }
}

/** 영상별 VR 방식 기억과 파일 이름으로 짐작하기. */
object VrModes {
    private fun sp(context: Context) = context.getSharedPreferences("vr", Context.MODE_PRIVATE)

    fun get(context: Context, item: PlayItem): VrMode =
        VrMode.of(sp(context).getString("mode:" + item.uri, null)) ?: guess(item.title, item.width, item.height)

    fun set(context: Context, item: PlayItem, mode: VrMode) {
        sp(context).edit().putString("mode:" + item.uri, mode.key).apply()
    }

    fun gyro(context: Context): Boolean = sp(context).getBoolean("gyro", false)
    fun setGyro(context: Context, on: Boolean) { sp(context).edit().putBoolean("gyro", on).apply() }

    private val token = Regex("[^a-z0-9]+")

    /** 흔히 쓰는 이름 표기(_180_LR, _TB, _360, MKX200, FISHEYE190 …)와 화면비로 짐작한다. 모르면 끈다. */
    fun guess(name: String, width: Int, height: Int): VrMode {
        val n = name.lowercase()
        val t = token.split(n).filter { it.isNotEmpty() }.toSet()
        val tb = t.any { it in setOf("tb", "ou", "3dv", "overunder", "topbottom") }
        val sbs = t.any { it in setOf("lr", "sbs", "3dh", "sidebyside") }
        return when {
            "mkx200" in n || "mkx220" in n || "fisheye200" in n -> VrMode.F200_SBS
            "fisheye" in n || "rf52" in t -> VrMode.F190_SBS
            "360" in t && tb -> VrMode.E360_TB
            "360" in t && sbs -> VrMode.E360_SBS
            "360" in t -> VrMode.E360
            ("180" in t || "vr180" in t || "vr" in t || sbs) && tb -> VrMode.E180_TB
            "180" in t || "vr180" in t || sbs -> VrMode.E180_SBS
            // VR 표시만 있고 좌우 두 화면 비율(2:1)이면 가장 흔한 180° 좌우로 본다.
            ("vr" in t || "oculus" in t || "quest" in t) && width > 0 && height > 0 && width.toFloat() / height in 1.8f..2.2f -> VrMode.E180_SBS
            else -> VrMode.OFF
        }
    }
}

/** 보는 방향·시야. 렌더 스레드가 읽으므로 @Volatile. */
class VrCamera {
    @Volatile var yaw = 0f
    @Volatile var pitch = 0f
    @Volatile var fovDeg = 80f
    /** 기기 회전(시작 자세 기준) 3x3, 행 우선. null이면 쓰지 않는다. */
    @Volatile var device: FloatArray? = null

    /** 화면 쪽에서 다시 그리게 걸어 두는 콜백(멈춘 상태에서도 정면 맞추기가 바로 보이게). */
    @Volatile var onChange: (() -> Unit)? = null

    fun recenter() {
        yaw = 0f
        pitch = 0f
        fovDeg = 80f
        resetDevice = true
        onChange?.invoke()
    }

    @Volatile var resetDevice = false
}

/**
 * VR 영상을 한쪽 눈 기준으로 펼쳐 보여 준다. 끌어서 둘러보기, 두 손가락으로 시야 조절, 탭으로 조작 막대.
 * 재생은 그대로 [player]가 하고, 여기는 화면만 그린다.
 */
@Composable
fun VrVideo(
    player: Player,
    mode: VrMode,
    camera: VrCamera,
    gyro: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val tap by rememberUpdatedState(onTap)
    val view = remember(camera) { VrGlView(context, camera) }
    LaunchedEffect(mode) { view.setMode(mode) }
    DisposableEffect(player) {
        view.attach(player)
        onDispose { view.detach() }
    }
    DisposableEffect(gyro) {
        val tracker = if (gyro) DeviceTracker(context, camera) { view.requestRender() }.also { it.start() } else null
        onDispose {
            tracker?.stop()
            camera.device = null
            view.requestRender()
        }
    }
    // 손가락은 영상 뷰가 아니라 그 위에 덮은 칸이 받는다. 안드로이드 뷰가 받으면 같은 자리 아래의
    // 화면(목록)으로도 터치가 넘어가 뒤에 있는 버튼이 눌렸다.
    Box(modifier) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        Box(
            Modifier
                .matchParentSize()
                // 두 번 탭을 기다리지 않아 탭이 바로 먹는다(기다리는 사이 다시 누르면 막 나타난 버튼이 눌렸다).
                // 정면 맞추기는 VR 메뉴에 있다.
                .pointerInput(camera) { detectTapGestures(onTap = { tap() }) }
                .pointerInput(camera) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val slop = viewConfiguration.touchSlop
                        var moving = false
                        var panSum = Offset.Zero
                        var zoomSum = 1f
                        do {
                            val event = awaitPointerEvent()
                            // 손가락이 닿거나 떨어지는 순간은 중심점이 튀므로 건너뛴다(두 손가락 확대 뒤 한 손가락을 먼저 떼면 시점이 튀던 문제).
                            val steady = event.changes.none { it.changedToDownIgnoreConsumed() || it.changedToUpIgnoreConsumed() }
                            if (steady && !event.changes.any { it.isConsumed }) {
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                if (!moving) {
                                    panSum += pan
                                    zoomSum *= zoom
                                    val span = event.calculateCentroidSize(useCurrent = false)
                                    moving = panSum.getDistance() > slop || abs(1f - zoomSum) * span > slop
                                }
                                if (moving) {
                                    val h = size.height.coerceAtLeast(1)
                                    // 화면 높이만큼 끌면 시야 높이만큼 돈다(손가락을 화면이 따라오는 느낌).
                                    val radPerPx = Math.toRadians(camera.fovDeg.toDouble()).toFloat() / h
                                    camera.yaw += pan.x * radPerPx
                                    camera.pitch = (camera.pitch + pan.y * radPerPx).coerceIn(-1.5f, 1.5f)
                                    if (zoom.isFinite() && zoom > 0f) camera.fovDeg = (camera.fovDeg / zoom).coerceIn(30f, 120f)
                                    view.requestRender()
                                    // 끈 손가락은 탭으로 치지 않게 먹는다.
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        )
    }
}

private class VrGlView(context: Context, private val camera: VrCamera) : GLSurfaceView(context) {
    private val renderer = VrRenderer(camera) { requestRender() }
    private var player: Player? = null
    private var surface: Surface? = null

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        renderer.onSurface = { s -> post { setSurface(s) } }
        camera.onChange = { requestRender() }
    }

    fun setMode(m: VrMode) {
        renderer.mode = m
        requestRender()
    }

    fun attach(p: Player) {
        player = p
        surface?.let { p.setVideoSurface(it) }
    }

    fun detach() {
        surface?.let { player?.clearVideoSurface(it) }
        player = null
    }

    private fun setSurface(s: Surface) {
        val old = surface
        surface = s
        player?.let { p ->
            if (old != null) p.clearVideoSurface(old)
            p.setVideoSurface(s)
        }
        old?.release()
    }

    override fun onDetachedFromWindow() {
        detach()
        super.onDetachedFromWindow()
        surface?.release()
        surface = null
        renderer.release()
        camera.onChange = null
    }
}

private class VrRenderer(private val camera: VrCamera, private val onFrame: () -> Unit) : GLSurfaceView.Renderer {
    @Volatile var mode: VrMode = VrMode.E180_SBS
    var onSurface: ((Surface) -> Unit)? = null

    private var program = 0
    private var tex = 0
    private var st: SurfaceTexture? = null
    private val stMatrix = FloatArray(16)
    private var aspect = 1f
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = link(VERTEX, FRAGMENT)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        tex = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        st?.release()
        val s = SurfaceTexture(tex).apply { setOnFrameAvailableListener { onFrame() } }
        st = s
        android.opengl.Matrix.setIdentityM(stMatrix, 0)
        onSurface?.invoke(Surface(s))
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspect = width.toFloat() / height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        val s = st ?: return
        runCatching {
            s.updateTexImage()
            s.getTransformMatrix(stMatrix)
        }
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val m = mode
        if (m == VrMode.OFF) return
        GLES20.glUseProgram(program)
        val ty = tan(Math.toRadians(camera.fovDeg / 2.0)).toFloat()
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uScale"), ty * aspect, ty)
        GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(program, "uRot"), 1, false, rotation(), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uSt"), 1, false, stMatrix, 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uFish"), if (m.fisheye) 1 else 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uCover"), m.cover)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uStereo"), m.stereo)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTex"), 0)
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
    }

    /** 끌기(좌우·상하) 다음에 기기 회전을 곱한 3x3, GL 규칙(열 우선). */
    private fun rotation(): FloatArray {
        val y = camera.yaw
        val p = camera.pitch
        val cy = cos(y); val sy = sin(y); val cp = cos(p); val sp = sin(p)
        // R = Ry(yaw) * Rx(pitch), 행 우선
        val r = floatArrayOf(
            cy, sy * sp, sy * cp,
            0f, cp, -sp,
            -sy, cy * sp, cy * cp,
        )
        val d = camera.device
        val out = if (d != null) mul(r, d) else r
        // 행 우선 → 열 우선
        return floatArrayOf(out[0], out[3], out[6], out[1], out[4], out[7], out[2], out[5], out[8])
    }

    fun release() {
        st?.release()
        st = null
    }

    companion object {
        fun mul(a: FloatArray, b: FloatArray): FloatArray = FloatArray(9) { i ->
            val r = i / 3
            val c = i % 3
            a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        }

        private fun link(vs: String, fs: String): Int {
            fun compile(type: Int, src: String) = GLES20.glCreateShader(type).also {
                GLES20.glShaderSource(it, src)
                GLES20.glCompileShader(it)
            }
            return GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, compile(GLES20.GL_VERTEX_SHADER, vs))
                GLES20.glAttachShader(it, compile(GLES20.GL_FRAGMENT_SHADER, fs))
                GLES20.glLinkProgram(it)
            }
        }

        private const val VERTEX = """
attribute vec2 aPos;
varying vec2 vNdc;
void main() {
    vNdc = aPos;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

        // 화면 한 점마다 보는 방향을 구해, 원본 영상(왼쪽 눈)에서 그 방향의 점을 가져온다.
        private const val FRAGMENT = """
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform samplerExternalOES uTex;
uniform mat4 uSt;
uniform mat3 uRot;
uniform vec2 uScale;
uniform int uFish;
uniform float uCover;
uniform int uStereo;
varying vec2 vNdc;
const float PI = 3.14159265;
void main() {
    vec3 d = normalize(uRot * vec3(vNdc.x * uScale.x, vNdc.y * uScale.y, -1.0));
    vec2 uv;
    if (uFish == 0) {
        float lon = atan(d.x, -d.z);
        float lat = asin(clamp(d.y, -1.0, 1.0));
        if (abs(lon) > uCover * 0.5) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }
        uv = vec2(lon / uCover + 0.5, lat / PI + 0.5);
    } else {
        float theta = acos(clamp(-d.z, -1.0, 1.0));
        if (theta > uCover * 0.5) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }
        float l = length(d.xy);
        vec2 dir = l > 0.00001 ? d.xy / l : vec2(0.0);
        uv = vec2(0.5) + dir * (theta / uCover);
    }
    if (uStereo == 1) uv.x *= 0.5;
    else if (uStereo == 2) uv.y = 0.5 + uv.y * 0.5;
    gl_FragColor = texture2D(uTex, (uSt * vec4(uv, 0.0, 1.0)).xy);
}
"""
    }
}

/** 기기 자세 → 시작 자세 기준 회전. 화면 방향(가로·세로)에 맞춰 축을 바꿔 준다. */
private class DeviceTracker(context: Context, private val camera: VrCamera, private val onChange: () -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val sensor = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val raw = FloatArray(9)
    private val remapped = FloatArray(9)
    private var start: FloatArray? = null

    fun start() {
        camera.resetDevice = true
        sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = sm.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(raw, e.values)
        @Suppress("DEPRECATION")
        val rot = wm.defaultDisplay.rotation
        val (x, y) = when (rot) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(raw, x, y, remapped)
        // remapped: 화면 좌표 → 세계 좌표. 시작 자세의 역을 곱해 '시작 때 보던 쪽 = 정면'으로 만든다.
        if (camera.resetDevice || start == null) {
            start = remapped.copyOf()
            camera.resetDevice = false
        }
        val s = start!!
        val st = floatArrayOf(s[0], s[3], s[6], s[1], s[4], s[7], s[2], s[5], s[8]) // 전치 = 역
        camera.device = VrRenderer.mul(st, remapped)
        onChange()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
