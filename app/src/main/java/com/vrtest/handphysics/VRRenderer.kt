package com.vrtest.handphysics

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class VRRenderer(
    private val context: Context,
    onToggleCamQuality: () -> Unit
) : GLSurfaceView.Renderer {

    private val physicsWorld = PhysicsWorld(onToggleCamQuality)

    private var shaderProgram = 0
    private lateinit var cubeBuffer: FloatBuffer

    // Head pose from Gyroscope & Accelerometer
    private val headRotationMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val headOffset = floatArrayOf(0f, 0.25f, 0f)
    private val headVelocity = floatArrayOf(0f, 0f, 0f)

    @Volatile
    private var currentHand = HandTrackingState()

    private var screenWidth = 1920
    private var screenHeight = 1080
    private var lastFrameTime = System.nanoTime()

    // Bone connections for the White 3D Articulated Hand Model
    private val handBones = listOf(
        0 to 1, 1 to 2, 2 to 3, 3 to 4,       // Thumb
        0 to 5, 5 to 6, 6 to 7, 7 to 8,       // Index
        0 to 9, 9 to 10, 10 to 11, 11 to 12,  // Middle
        0 to 13, 13 to 14, 14 to 15, 15 to 16,// Ring
        0 to 17, 17 to 18, 18 to 19, 19 to 20,// Pinky
        5 to 9, 9 to 13, 13 to 17             // Palm knuckles
    )

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // Simple neutral gray background
        GLES30.glClearColor(0.42f, 0.42f, 0.44f, 1.0f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)

        val vertexShaderCode = """
            #version 300 es
            layout(location = 0) in vec3 aPosition;
            layout(location = 1) in vec3 aNormal;
            uniform mat4 uMVPMatrix;
            uniform vec3 uColor;
            out vec3 vColor;
            void main() {
                gl_Position = uMVPMatrix * vec4(aPosition, 1.0);
                vec3 lightDir = normalize(vec3(0.4, 0.9, 0.3));
                float diff = max(dot(aNormal, lightDir), 0.45);
                vColor = uColor * diff;
            }
        """.trimIndent()

        val fragmentShaderCode = """
            #version 300 es
            precision mediump float;
            in vec3 vColor;
            out vec4 fragColor;
            void main() {
                fragColor = vec4(vColor, 1.0);
            }
        """.trimIndent()

        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexShaderCode)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentShaderCode)
        shaderProgram = GLES30.glCreateProgram().also {
            GLES30.glAttachShader(it, vs)
            GLES30.glAttachShader(it, fs)
            GLES30.glLinkProgram(it)
        }

        cubeBuffer = createUnitCubeBuffer()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        screenWidth = width
        screenHeight = height
    }

    fun updateHeadRotation(matrix: FloatArray) {
        System.arraycopy(matrix, 0, headRotationMatrix, 0, 16)
    }

    fun updateHeadAcceleration(accel: FloatArray, dt: Float) {
        for (i in 0..2) {
            headVelocity[i] = (headVelocity[i] + accel[i] * dt * 0.4f) * 0.85f
            headOffset[i] += headVelocity[i] * dt
        }
        headOffset[0] *= 0.92f
        headOffset[1] = 0.25f + (headOffset[1] - 0.25f) * 0.92f
        headOffset[2] *= 0.92f
    }

    fun updateHandTracking(state: HandTrackingState) {
        currentHand = state
    }

    fun triggerInstantSwordGrip(): Boolean {
        val invHeadRot = FloatArray(16)
        Matrix.transposeM(invHeadRot, 0, headRotationMatrix, 0)
        val handState = currentHand
        val fallbackGrip = localToWorld(floatArrayOf(0.22f, -0.15f, -0.55f), invHeadRot)
        val targetPos = if (handState.isDetected) localToWorld(handState.palmPosition, invHeadRot) else fallbackGrip
        return physicsWorld.toggleInstantSwordGrip(targetPos)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = (now - lastFrameTime) * 1e-9f
        lastFrameTime = now

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(shaderProgram)

        val invHeadRot = FloatArray(16)
        Matrix.transposeM(invHeadRot, 0, headRotationMatrix, 0)

        val handState = currentHand
        val worldJoints = handState.landmarks3D.map { localToWorld(it, invHeadRot) }
        val palmWorld = localToWorld(handState.palmPosition, invHeadRot)
        val fallbackGripPos = localToWorld(floatArrayOf(0.22f, -0.15f, -0.55f), invHeadRot)
        val indexTipWorld = localToWorld(handState.indexTipPosition, invHeadRot)
        val lookDir = floatArrayOf(-invHeadRot[8], -invHeadRot[9], -invHeadRot[10])

        physicsWorld.step(
            dt = dt,
            handDetected = handState.isDetected,
            palmWorldPos = palmWorld,
            fallbackGripPos = fallbackGripPos,
            indexTipWorldPos = indexTipWorld,
            lookDir = lookDir,
            isGrabbing = handState.isGrabbing,
            isPointing = handState.isPointing
        )

        val halfWidth = screenWidth / 2
        val aspect = halfWidth.toFloat() / screenHeight.toFloat()
        val ipd = 0.032f

        // Left Eye
        GLES30.glViewport(0, 0, halfWidth, screenHeight)
        renderEye(-ipd, aspect, worldJoints, handState)

        // Right Eye
        GLES30.glViewport(halfWidth, 0, halfWidth, screenHeight)
        renderEye(ipd, aspect, worldJoints, handState)
    }

    private fun renderEye(eyeOffsetX: Float, aspect: Float, worldJoints: List<FloatArray>, handState: HandTrackingState) {
        val projMatrix = FloatArray(16)
        Matrix.perspectiveM(projMatrix, 0, 75f, aspect, 0.05f, 30f)

        val viewMatrix = FloatArray(16)
        Matrix.setIdentityM(viewMatrix, 0)
        Matrix.translateM(viewMatrix, 0, -eyeOffsetX, 0f, 0f)
        Matrix.multiplyMM(viewMatrix, 0, viewMatrix.copyOf(), 0, headRotationMatrix, 0)
        Matrix.translateM(viewMatrix, 0, -headOffset[0], -headOffset[1], -headOffset[2])

        val vpMatrix = FloatArray(16)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        // 1. Single Simple Floor Slab
        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(0f, -1.03f, 0f),
            size = floatArrayOf(12f, 0.06f, 12f),
            color = floatArrayOf(0.32f, 0.32f, 0.34f)
        )

        // 2. Draw Physics Objects & Furniture
        for (body in physicsWorld.bodies) {
            drawBox(vpMatrix, body.pos, body.category.size, body.category.color)
        }

        // 3. Draw Scattered 3D Menu Blocks Around User
        for (block in physicsWorld.menuBlocks) {
            val scale = if (block.cooldown > 0f) block.size * 0.7f else block.size
            drawBox(vpMatrix, block.pos, floatArrayOf(scale, scale, scale), block.color)
        }

        // 4. Draw Pure White 3D Articulated Hand Model
        if (handState.isDetected && worldJoints.size == 21) {
            val pureWhite = floatArrayOf(1.0f, 1.0f, 1.0f)

            for (i in worldJoints.indices) {
                val jointSize = if (i == 8 && handState.isPointing) 0.032f else 0.022f
                drawBox(vpMatrix, worldJoints[i], floatArrayOf(jointSize, jointSize, jointSize), pureWhite)
            }

            for ((startIdx, endIdx) in handBones) {
                val p1 = worldJoints[startIdx]
                val p2 = worldJoints[endIdx]
                val mid = floatArrayOf((p1[0] + p2[0]) * 0.5f, (p1[1] + p2[1]) * 0.5f, (p1[2] + p2[2]) * 0.5f)
                drawBox(vpMatrix, mid, floatArrayOf(0.016f, 0.016f, 0.016f), pureWhite)
            }

            if (handState.isPointing) {
                val tip = worldJoints[8]
                val previewPos = floatArrayOf(tip[0], tip[1] + 0.08f, tip[2])
                drawBox(vpMatrix, previewPos, floatArrayOf(0.04f, 0.04f, 0.04f), pureWhite)
            }
        }
    }

    private fun localToWorld(localPos: FloatArray, invHeadRot: FloatArray): FloatArray {
        val vec = floatArrayOf(localPos[0], localPos[1], localPos[2], 1f)
        val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, invHeadRot, 0, vec, 0)
        return floatArrayOf(out[0] + headOffset[0], out[1] + headOffset[1], out[2] + headOffset[2])
    }

    private fun drawBox(vpMatrix: FloatArray, pos: FloatArray, size: FloatArray, color: FloatArray) {
        val modelMatrix = FloatArray(16)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, pos[0], pos[1], pos[2])
        Matrix.scaleM(modelMatrix, 0, size[0], size[1], size[2])

        val mvpMatrix = FloatArray(16)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        val mvpHandle = GLES30.glGetUniformLocation(shaderProgram, "uMVPMatrix")
        val colorHandle = GLES30.glGetUniformLocation(shaderProgram, "uColor")

        GLES30.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES30.glUniform3fv(colorHandle, 1, color, 0)

        cubeBuffer.position(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, cubeBuffer)
        GLES30.glEnableVertexAttribArray(0)

        cubeBuffer.position(3)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, cubeBuffer)
        GLES30.glEnableVertexAttribArray(1)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 36)
    }

    private fun compileShader(type: Int, code: String): Int {
        return GLES30.glCreateShader(type).also { shader ->
            GLES30.glShaderSource(shader, code)
            GLES30.glCompileShader(shader)
        }
    }

    private fun createUnitCubeBuffer(): FloatBuffer {
        val vertices = floatArrayOf(
            // Front
            -0.5f,-0.5f, 0.5f,  0f, 0f, 1f,   0.5f,-0.5f, 0.5f,  0f, 0f, 1f,   0.5f, 0.5f, 0.5f,  0f, 0f, 1f,
            -0.5f,-0.5f, 0.5f,  0f, 0f, 1f,   0.5f, 0.5f, 0.5f,  0f, 0f, 1f,  -0.5f, 0.5f, 0.5f,  0f, 0f, 1f,
            // Back
            -0.5f,-0.5f,-0.5f,  0f, 0f,-1f,  -0.5f, 0.5f,-0.5f,  0f, 0f,-1f,   0.5f, 0.5f,-0.5f,  0f, 0f,-1f,
            -0.5f,-0.5f,-0.5f,  0f, 0f,-1f,   0.5f, 0.5f,-0.5f,  0f, 0f,-1f,   0.5f,-0.5f,-0.5f,  0f, 0f,-1f,
            // Left
            -0.5f,-0.5f,-0.5f, -1f, 0f, 0f,  -0.5f,-0.5f, 0.5f, -1f, 0f, 0f,  -0.5f, 0.5f, 0.5f, -1f, 0f, 0f,
            -0.5f,-0.5f,-0.5f, -1f, 0f, 0f,  -0.5f, 0.5f, 0.5f, -1f, 0f, 0f,  -0.5f, 0.5f,-0.5f, -1f, 0f, 0f,
            // Right
             0.5f,-0.5f,-0.5f,  1f, 0f, 0f,   0.5f, 0.5f,-0.5f,  1f, 0f, 0f,   0.5f, 0.5f, 0.5f,  1f, 0f, 0f,
             0.5f,-0.5f,-0.5f,  1f, 0f, 0f,   0.5f, 0.5f, 0.5f,  1f, 0f, 0f,   0.5f,-0.5f, 0.5f,  1f, 0f, 0f,
            // Top
            -0.5f, 0.5f,-0.5f,  0f, 1f, 0f,  -0.5f, 0.5f, 0.5f,  0f, 1f, 0f,   0.5f, 0.5f, 0.5f,  0f, 1f, 0f,
            -0.5f, 0.5f,-0.5f,  0f, 1f, 0f,   0.5f, 0.5f, 0.5f,  0f, 1f, 0f,   0.5f, 0.5f,-0.5f,  0f, 1f, 0f,
            // Bottom
            -0.5f,-0.5f,-0.5f,  0f,-1f, 0f,   0.5f,-0.5f,-0.5f,  0f,-1f, 0f,   0.5f,-0.5f, 0.5f,  0f,-1f, 0f,
            -0.5f,-0.5f,-0.5f,  0f,-1f, 0f,   0.5f,-0.5f, 0.5f,  0f,-1f, 0f,  -0.5f,-0.5f, 0.5f,  0f,-1f, 0f
        )
        return ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(vertices)
                position(0)
            }
    }
}
