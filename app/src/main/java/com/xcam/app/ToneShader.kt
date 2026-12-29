package com.xcam.app

import android.opengl.GLES11Ext
import android.opengl.GLES20

class ToneShader {
    var programId: Int = 0
        private set

    private var positionHandle: Int = 0
    private var texCoordHandle: Int = 0
    private var textureHandle: Int = 0
    private var contrastHandle: Int = 0
    private var saturationHandle: Int = 0
    private var warmthHandle: Int = 0
    private var sharpnessHandle: Int = 0
    private var texelSizeHandle: Int = 0

    fun init() {
        val vertexShader = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """.trimIndent()

        val fragmentShader = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uWarmth;
            uniform float uSharpness;
            uniform vec2 uTexelSize;

            void main() {
                vec3 color = texture2D(uTexture, vTexCoord).rgb;

                if (uSharpness > 0.001) {
                    vec3 top = texture2D(uTexture, vTexCoord + vec2(0.0, uTexelSize.y)).rgb;
                    vec3 bottom = texture2D(uTexture, vTexCoord - vec2(0.0, uTexelSize.y)).rgb;
                    vec3 left = texture2D(uTexture, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb;
                    vec3 right = texture2D(uTexture, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb;
                    vec3 blur = (top + bottom + left + right) * 0.25;
                    color = clamp(color + (color - blur) * uSharpness, 0.0, 1.0);
                }

                color = ((color - 0.5) * uContrast) + 0.5;

                float luma = dot(color, vec3(0.299, 0.587, 0.114));
                color = mix(vec3(luma), color, uSaturation);

                color.r += uWarmth * 0.5;
                color.b -= uWarmth * 0.5;

                gl_FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
            }
        """.trimIndent()

        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexShader)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShader)

        programId = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vShader)
            GLES20.glAttachShader(prog, fShader)
            GLES20.glLinkProgram(prog)
        }

        positionHandle = GLES20.glGetAttribLocation(programId, "aPosition")
        texCoordHandle = GLES20.glGetAttribLocation(programId, "aTexCoord")
        textureHandle = GLES20.glGetUniformLocation(programId, "uTexture")
        contrastHandle = GLES20.glGetUniformLocation(programId, "uContrast")
        saturationHandle = GLES20.glGetUniformLocation(programId, "uSaturation")
        warmthHandle = GLES20.glGetUniformLocation(programId, "uWarmth")
        sharpnessHandle = GLES20.glGetUniformLocation(programId, "uSharpness")
        texelSizeHandle = GLES20.glGetUniformLocation(programId, "uTexelSize")
    }

    fun draw(
        externalTextureId: Int,
        vertexBuffer: java.nio.FloatBuffer,
        texCoordBuffer: java.nio.FloatBuffer,
        settings: CameraSettings,
        width: Int,
        height: Int
    ) {
        GLES20.glUseProgram(programId)

        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        GLES20.glEnableVertexAttribArray(texCoordHandle)
        GLES20.glVertexAttribPointer(texCoordHandle, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, externalTextureId)
        GLES20.glUniform1i(textureHandle, 0)

        GLES20.glUniform1f(contrastHandle, settings.contrast)
        GLES20.glUniform1f(saturationHandle, settings.saturation)
        GLES20.glUniform1f(warmthHandle, settings.warmth)
        GLES20.glUniform1f(sharpnessHandle, settings.sharpness)

        val w = if (width > 0) width.toFloat() else 1080f
        val h = if (height > 0) height.toFloat() else 1920f
        GLES20.glUniform2f(texelSizeHandle, 1f / w, 1f / h)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(texCoordHandle)
    }

    private fun compileShader(type: Int, source: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
        }
    }
}

