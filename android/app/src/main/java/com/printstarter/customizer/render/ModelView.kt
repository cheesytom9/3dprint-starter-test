package com.printstarter.customizer.render

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.printstarter.customizer.geometry.Mesh
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/**
 * 3D preview of a mesh. Drag to turn it, pinch to zoom. The build plate is the
 * XY plane, so the part is shown standing the way it will print.
 */
@SuppressLint("ViewConstructor")
class ModelView(context: Context) : GLSurfaceView(context) {
    private val renderer = MeshRenderer()
    private var lastX = 0f
    private var lastY = 0f
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            renderer.zoom = (renderer.zoom / detector.scaleFactor).coerceIn(0.4f, 3f)
            requestRender()
            return true
        }
    })

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    private var shown: Mesh? = null

    fun setMesh(mesh: Mesh) {
        if (mesh === shown) return
        shown = mesh
        queueEvent { renderer.upload(mesh) }
        requestRender()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x; lastY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1 && !scaleDetector.isInProgress) {
                renderer.yaw += (event.x - lastX) * 0.4f
                renderer.pitch = (renderer.pitch + (event.y - lastY) * 0.4f).coerceIn(-89f, 89f)
                lastX = event.x; lastY = event.y
                requestRender()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Resume dragging from the finger that stays down without a jump.
                val remaining = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(remaining); lastY = event.getY(remaining)
            }
        }
        return true
    }
}

private class MeshRenderer : GLSurfaceView.Renderer {
    @Volatile var yaw = -35f
    @Volatile var pitch = 30f
    @Volatile var zoom = 1f

    private var program = 0
    private var vertexBuffer: FloatBuffer? = null
    private var vertexCount = 0
    private val centre = FloatArray(3)
    private var radius = 10f
    private var aspect = 1f

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val tmp = FloatArray(16)

    /** Flattens the mesh into per-triangle position + normal pairs (flat shading). */
    fun upload(mesh: Mesh) {
        val data = FloatArray(mesh.triangleCount * 18)
        var i = 0
        mesh.forEachTriangle { a, b, c ->
            val n = ((b - a) cross (c - a)).normalized()
            for (v in arrayOf(a, b, c)) {
                data[i++] = v.x.toFloat(); data[i++] = v.y.toFloat(); data[i++] = v.z.toFloat()
                data[i++] = n.x.toFloat(); data[i++] = n.y.toFloat(); data[i++] = n.z.toFloat()
            }
        }
        vertexBuffer = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply { put(data); position(0) }
        vertexCount = mesh.triangleCount * 3
        val (lo, hi) = mesh.bounds()
        centre[0] = ((lo.x + hi.x) / 2).toFloat()
        centre[1] = ((lo.y + hi.y) / 2).toFloat()
        centre[2] = ((lo.z + hi.z) / 2).toFloat()
        radius = max(1.0, (hi - lo).length() / 2).toFloat()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.96f, 0.97f, 0.98f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        program = link(VERTEX_SHADER, FRAGMENT_SHADER)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspect = width.toFloat() / max(1, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val buffer = vertexBuffer ?: return

        // Fit the part's bounding sphere in view, whatever its size.
        val distance = radius * 2.8f * zoom
        Matrix.perspectiveM(proj, 0, 40f, aspect, distance / 20f, distance * 4f)
        Matrix.setLookAtM(view, 0, 0f, -distance, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, pitch, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, yaw, 0f, 0f, 1f)
        Matrix.translateM(model, 0, -centre[0], -centre[1], -centre[2])
        Matrix.multiplyMM(tmp, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, tmp, 0)

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uModel"), 1, false, model, 0)

        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val nrm = GLES20.glGetAttribLocation(program, "aNormal")
        buffer.position(0)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 24, buffer)
        GLES20.glEnableVertexAttribArray(pos)
        buffer.position(3)
        GLES20.glVertexAttribPointer(nrm, 3, GLES20.GL_FLOAT, false, 24, buffer)
        GLES20.glEnableVertexAttribArray(nrm)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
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

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            uniform mat4 uModel;
            attribute vec3 aPos;
            attribute vec3 aNormal;
            varying vec3 vNormal;
            void main() {
                vNormal = mat3(uModel) * aNormal;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        // Key light from the upper left of the viewer plus a soft fill, so every
        // face of the part is readable whichever way it's turned.
        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec3 vNormal;
            void main() {
                vec3 n = normalize(vNormal);
                vec3 key = normalize(vec3(-0.4, -0.8, 0.6));
                vec3 fill = normalize(vec3(0.6, -0.3, -0.4));
                float light = 0.28 + 0.62 * max(dot(n, key), 0.0) + 0.22 * max(dot(n, fill), 0.0);
                gl_FragColor = vec4(vec3(0.24, 0.47, 0.78) * light, 1.0);
            }
        """
    }
}
