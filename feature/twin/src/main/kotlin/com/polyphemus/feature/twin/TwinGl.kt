package com.polyphemus.feature.twin

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** GL-thread helpers the twin's renderers share. */
internal object TwinGl {
    fun floatBuffer(n: Int): FloatBuffer =
        ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    fun genVao(): Int = IntArray(1).also { glGenVertexArrays(1, it, 0) }[0]

    fun genBuffer(): Int = IntArray(1).also { glGenBuffers(1, it, 0) }[0]

    fun shader(type: Int, src: String): Int {
        val s = glCreateShader(type)
        glShaderSource(s, src)
        glCompileShader(s)
        val status = IntArray(1)
        glGetShaderiv(s, GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "shader: ${glGetShaderInfoLog(s)}" }
        return s
    }

    fun program(vs: String, fs: String): Int {
        val p = glCreateProgram()
        glAttachShader(p, shader(GL_VERTEX_SHADER, vs))
        glAttachShader(p, shader(GL_FRAGMENT_SHADER, fs))
        glLinkProgram(p)
        val status = IntArray(1)
        glGetProgramiv(p, GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "link: ${glGetProgramInfoLog(p)}" }
        return p
    }
}
