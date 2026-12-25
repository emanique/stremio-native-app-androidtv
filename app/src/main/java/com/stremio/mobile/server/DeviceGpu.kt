package com.stremio.mobile.server

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import java.io.File

/**
 * The GPU of this device, for the Dashboard of the local server. Android always tells the model.
 * The load is only in system files that most makers do not let apps read: null when none answers.
 */
object DeviceGpu {
    val name: String? by lazy { runCatching(::readRenderer).getOrNull()?.takeIf { it.isNotBlank() } }

    // Adreno, Exynos, Amlogic (TV boxes) and other Mali drivers.
    private val loadFiles = listOf(
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/class/kgsl/kgsl-3d0/gpubusy",
        "/sys/kernel/gpu/gpu_busy",
        "/sys/class/mpgpu/utilization",
        "/sys/class/misc/mali0/device/utilization",
    )

    fun load(): Double? = loadFiles.firstNotNullOfOrNull { path ->
        runCatching { File(path).readText() }.getOrNull()?.let(::parseLoad)
    }

    /** "12 %" and "12" are a percentage; "busy total" are two counters of the last period. */
    internal fun parseLoad(text: String): Double? {
        val numbers = Regex("\\d+(\\.\\d+)?").findAll(text).map { it.value.toDouble() }.toList()
        val load = when (numbers.size) {
            1 -> numbers[0]
            2 -> if (numbers[1] > 0) numbers[0] / numbers[1] * 100 else 0.0
            else -> return null
        }
        return load.takeIf { it in 0.0..100.0 }
    }

    /** The model is only known to a drawing context, so a one-pixel one is opened for it. */
    private fun readRenderer(): String? {
        // The same display is used by the interface: it is never terminated here.
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) || count[0] == 0) return null
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        try {
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            return GLES20.glGetString(GLES20.GL_RENDERER)
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }
}
