package com.concept1.upscale10x

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Pure-GPU Lanczos-3 resampler (GLES2). Runs on any phone GPU:
 * Adreno (Snapdragon), Mali-G78 (Exynos 2100), Xclipse 940 (Exynos 2400).
 * Used as a built-in "model" so the GPU path always works even with zero
 * downloaded AI models.
 */
object GpuLanczos {

    private const val VS = """
        attribute vec2 aPos;
        varying vec2 vUv;
        void main() {
            vUv = aPos * 0.5 + 0.5;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
    """

    private const val FS = """
        precision highp float;
        uniform sampler2D uTex;
        uniform vec2 uSrcSize;
        uniform vec2 uDstSize;
        varying vec2 vUv;
        const float PI = 3.141592653589793;
        float lanczos(float x) {
            if (x == 0.0) return 1.0;
            if (x <= -3.0 || x >= 3.0) return 0.0;
            float px = PI * x;
            return 3.0 * sin(px) * sin(px / 3.0) / (px * px);
        }
        void main() {
            vec2 scale = uDstSize / uSrcSize;
            vec2 d = vUv * uDstSize;
            vec2 c = (d + 0.5) / scale - 0.5;
            vec2 i0 = floor(c) - 2.0;
            vec4 col = vec4(0.0);
            float wsum = 0.0;
            for (int j = 0; j < 6; j++) {
                for (int i = 0; i < 6; i++) {
                    vec2 p = i0 + vec2(float(i), float(j));
                    float w = lanczos(p.x - c.x) * lanczos(p.y - c.y);
                    col += texture2D(uTex, (p + 0.5) / uSrcSize) * w;
                    wsum += w;
                }
            }
            gl_FragColor = col / wsum;
        }
    """

    fun upscale(src: Bitmap, dstW: Int, dstH: Int): Bitmap {
        val bmp = if (src.config == Bitmap.Config.ARGB_8888) src
        else src.copy(Bitmap.Config.ARGB_8888, false)

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) throw RuntimeException("no EGL display")
        val ver = IntArray(2)
        if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) throw RuntimeException("eglInitialize failed")

        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) || num[0] < 1) {
            throw RuntimeException("no EGL config")
        }
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0)
        EGL14.eglMakeCurrent(display, surface, surface, context)

        try {
            val program = compile(VS, FS)
            val aPos = GLES20.glGetAttribLocation(program, "aPos")
            val uTex = GLES20.glGetUniformLocation(program, "uTex")
            val uSrc = GLES20.glGetUniformLocation(program, "uSrcSize")
            val uDst = GLES20.glGetUniformLocation(program, "uDstSize")

            // source texture
            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)

            // output texture + FBO
            val outTex = IntArray(1)
            GLES20.glGenTextures(1, outTex, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, outTex[0])
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                dstW, dstH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null as ByteBuffer?
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            val fbo = IntArray(1)
            GLES20.glGenFramebuffers(1, fbo, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, outTex[0], 0
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                throw RuntimeException("FBO incomplete")
            }

            GLES20.glViewport(0, 0, dstW, dstH)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform2f(uSrc, bmp.width.toFloat(), bmp.height.toFloat())
            GLES20.glUniform2f(uDst, dstW.toFloat(), dstH.toFloat())

            val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            quad.put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            val buf = ByteBuffer.allocateDirect(dstW * dstH * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, dstW, dstH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            GLES20.glFinish()

            val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
            out.copyPixelsFromBuffer(buf)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glDeleteFramebuffers(1, fbo, 0)
            GLES20.glDeleteTextures(1, outTex, 0)
            GLES20.glDeleteTextures(1, texIds, 0)
            GLES20.glDeleteProgram(program)
            if (bmp !== src) bmp.recycle()
            return out
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }

    private fun compile(vsSrc: String, fsSrc: String): Int {
        val vs = loadShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = loadShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) throw RuntimeException("link failed: " + GLES20.glGetProgramInfoLog(p))
        return p
    }

    private fun loadShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val status = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) throw RuntimeException("shader failed: " + GLES20.glGetShaderInfoLog(s))
        return s
    }
}
