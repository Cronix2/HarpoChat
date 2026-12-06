// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import app.calc.scientific.media.Ellipse
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Contexte EGL dessinant sur la surface d'entrée de l'encodeur (note 2026-12-06-v1.1-design.md).
 * Lié au fil qui le crée : tout le traitement d'une vidéo reste sur ce fil.
 */
internal class EglCore(encoderSurface: Surface) : AutoCloseable {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface

    init {
        check(display != EGL14.EGL_NO_DISPLAY) { "pas d'affichage EGL" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL indisponible" }
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "aucune configuration EGL enregistrable" }
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "contexte EGL refusé" }
        surface = EGL14.eglCreateWindowSurface(display, configs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(surface != EGL14.EGL_NO_SURFACE) { "surface EGL refusée" }
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "contexte EGL inutilisable" }
    }

    /** Envoie l'image dessinée à l'encodeur, au temps [ptsUs]. */
    fun present(ptsUs: Long) {
        EGLExt.eglPresentationTimeANDROID(display, surface, ptsUs * 1000)
        check(EGL14.eglSwapBuffers(display, surface)) { "image refusée par l'encodeur" }
    }

    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        // Pas d'eglTerminate : l'affichage par défaut est partagé avec l'interface de l'app.
        EGL14.eglReleaseThread()
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}

/**
 * Images décodées reçues dans une texture : le décodeur dessine sur [surface], et [await] attend
 * l'image suivante puis la rend disponible au contexte OpenGL courant.
 */
internal class DecodedFrames(texture: Int) : AutoCloseable {
    private val thread = HandlerThread("video-frames").apply { start() }
    private val lock = Object()
    private var available = false
    private val st = SurfaceTexture(texture).apply {
        setOnFrameAvailableListener({ synchronized(lock) { available = true; lock.notifyAll() } }, Handler(thread.looper))
    }
    val surface = Surface(st)
    val matrix = FloatArray(16)

    /** Attend l'image que le décodeur vient de rendre (au plus [timeoutMs]). */
    fun await(timeoutMs: Long = 2500) {
        synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!available) {
                val left = deadline - System.currentTimeMillis()
                check(left > 0) { "image décodée attendue en vain" }
                lock.wait(left)
            }
            available = false
        }
        st.updateTexImage()
        st.getTransformMatrix(matrix)
    }

    override fun close() {
        surface.release()
        st.release()
        thread.quitSafely()
    }
}

/**
 * Dessin des images d'une vidéo sur la carte graphique :
 *
 * 1. l'image décodée (texture externe) est tournée et réduite à [width]×[height] dans une case de la
 *    réserve (quatre échantillons par pixel, comme l'échantillonnage processeur) ;
 * 2. une case peut être relue en pixels pour la détection des visages ;
 * 3. une case est dessinée sur la surface de l'encodeur, puis chaque ovale est recouvert de noir.
 *
 * Dans une case, la ligne 0 de la texture est le haut de l'image : la relecture donne directement
 * les lignes dans l'ordre d'un Bitmap.
 */
internal class FrameRenderer(private val width: Int, private val height: Int, rotation: Int, slots: Int) : AutoCloseable {
    val externalTexture: Int
    private val textures = IntArray(slots)
    private val framebuffers = IntArray(slots)
    private val toSlot: Int
    private val toScreen: Int
    private val ellipse: Int
    private val quad: FloatBuffer = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val box: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val rot = GpuMath.displayToTexture(rotation)

    init {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        externalTexture = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, externalTexture)
        params(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        GLES20.glGenTextures(slots, textures, 0)
        GLES20.glGenFramebuffers(slots, framebuffers, 0)
        for (i in 0 until slots) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[i])
            params(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffers[i])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, textures[i], 0)
            check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "réserve d'images incomplète" }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        toSlot = program(VS_SLOT, FS_SLOT)
        toScreen = program(VS_SCREEN, FS_SCREEN)
        ellipse = program(VS_ELLIPSE, FS_ELLIPSE)
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "initialisation graphique refusée" }
    }

    /** Étape 1 : l'image décodée, de matrice [st], dans la case [slot]. */
    fun drawToSlot(slot: Int, st: FloatArray) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffers[slot])
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(toSlot)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, externalTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(toSlot, "sTex"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(toSlot, "uSt"), 1, false, st, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(toSlot, "uRs"), rot[0], rot[1], rot[2])
        GLES20.glUniform3f(GLES20.glGetUniformLocation(toSlot, "uRt"), rot[3], rot[4], rot[5])
        GLES20.glUniform2f(GLES20.glGetUniformLocation(toSlot, "uQ"), 0.25f / width, 0.25f / height)
        drawQuad(toSlot, quad)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    /** Étape 2 : pixels RGBA de la case [slot] dans [out] (width × height × 4 octets), du haut vers le bas. */
    fun read(slot: Int, out: ByteBuffer) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffers[slot])
        out.clear()
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, out)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        out.rewind()
    }

    /** Étape 3 : la case [slot] sur la surface de l'encodeur, ovales [masks] en noir. */
    fun drawToScreen(slot: Int, masks: List<Ellipse>) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(toScreen)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(toScreen, "sTex"), 0)
        drawQuad(toScreen, quad)
        if (masks.isEmpty()) return
        GLES20.glUseProgram(ellipse)
        for (e in masks) {
            val q = GpuMath.ellipseQuad(e, width, height)
            box.clear(); box.put(floatArrayOf(q[0], q[3], q[2], q[3], q[0], q[1], q[2], q[1])).rewind()
            // Le test d'appartenance se fait en pixels, au centre de chaque pixel, comme sur le processeur.
            GLES20.glUniform4f(GLES20.glGetUniformLocation(ellipse, "uE"), e.cx, e.cy, e.rx, e.ry)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(ellipse, "uH"), height.toFloat())
            drawQuad(ellipse, box)
        }
    }

    private fun drawQuad(prog: Int, data: FloatBuffer) {
        val loc = GLES20.glGetAttribLocation(prog, "aPos")
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, 2, GLES20.GL_FLOAT, false, 0, data)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(loc)
    }

    /** Efface les cases (aucune image ne reste dans la mémoire graphique), puis libère tout. */
    override fun close() {
        for (fb in framebuffers) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glDeleteFramebuffers(framebuffers.size, framebuffers, 0)
        GLES20.glDeleteTextures(textures.size, textures, 0)
        GLES20.glDeleteTextures(1, intArrayOf(externalTexture), 0)
        listOf(toSlot, toScreen, ellipse).forEach { GLES20.glDeleteProgram(it) }
    }

    private companion object {
        fun params(target: Int) {
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        fun floats(vararg v: Float): FloatBuffer =
            ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v); rewind() }

        fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader refusé : " + GLES20.glGetShaderInfoLog(s) }
            return s
        }

        fun program(vs: String, fs: String): Int {
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(p)
            val ok = IntArray(1)
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "programme refusé : " + GLES20.glGetProgramInfoLog(p) }
            return p
        }

        // Vers une case : y = -1 (ligne 0) est le haut de l'image (v = 0).
        const val VS_SLOT = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() { vUv = (aPos + 1.0) * 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }
        """
        const val FS_SLOT = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES sTex;
            uniform mat4 uSt;
            uniform vec3 uRs;
            uniform vec3 uRt;
            uniform vec2 uQ;
            varying vec2 vUv;
            vec4 tap(vec2 uv) {
                vec3 p = vec3(uv, 1.0);
                vec4 tc = uSt * vec4(dot(uRs, p), dot(uRt, p), 0.0, 1.0);
                return texture2D(sTex, tc.xy);
            }
            void main() {
                gl_FragColor = 0.25 * (tap(vUv + vec2(-uQ.x, -uQ.y)) + tap(vUv + vec2(uQ.x, -uQ.y))
                    + tap(vUv + vec2(-uQ.x, uQ.y)) + tap(vUv + uQ));
            }
        """
        // Vers l'encodeur : y = +1 est le haut de l'image ; la case est lue avec t = v.
        const val VS_SCREEN = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() { vUv = vec2((aPos.x + 1.0) * 0.5, (1.0 - aPos.y) * 0.5); gl_Position = vec4(aPos, 0.0, 1.0); }
        """
        const val FS_SCREEN = """
            precision mediump float;
            uniform sampler2D sTex;
            varying vec2 vUv;
            void main() { gl_FragColor = texture2D(sTex, vUv); }
        """
        const val VS_ELLIPSE = """
            attribute vec2 aPos;
            void main() { gl_Position = vec4(aPos, 0.0, 1.0); }
        """
        // Noir dans l'ovale (pixels de la sortie, y vers le bas), rien autour.
        const val FS_ELLIPSE = """
            precision highp float;
            uniform vec4 uE;
            uniform float uH;
            void main() {
                vec2 px = vec2(gl_FragCoord.x, uH - gl_FragCoord.y);
                vec2 d = (px - uE.xy) / uE.zw;
                if (dot(d, d) > 1.0) discard;
                gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
            }
        """
    }
}
