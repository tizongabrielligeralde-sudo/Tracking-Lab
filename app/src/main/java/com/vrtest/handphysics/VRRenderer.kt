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
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class VRRenderer(
    private val context: Context,
    private val onToggleCamQuality: () -> Unit
) : GLSurfaceView.Renderer {

    val physicsWorld = PhysicsWorld()

    var useGyro: Boolean = true
    var useAccelerometer: Boolean = true
    var lensMode: Int = 0 // 0 = Normal (75°), 1 = Wide (95°), 2 = Zoom (55°)

    @Volatile
    private var stickX: Float = 0f

    @Volatile
    private var stickY: Float = 0f

    private var shaderProgram = 0
    private lateinit var cubeBuffer: FloatBuffer
    private lateinit var cylinderBuffer: FloatBuffer
    private var cylinderVertexCount: Int = 0

    // Head pose & recenter state
    private val headRotationMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val recenterInverseMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var hasInitialRecenter = false

    private val headOffset = floatArrayOf(0f, 0.25f, 0f)
    private val headVelocity = floatArrayOf(0f, 0f, 0f)

    @Volatile
    private var currentHand = HandTrackingState()

    private var screenWidth = 1920
    private var screenHeight = 1080
    private var lastFrameTime = System.nanoTime()

    private data class BoneSpec(val startIdx: Int, val endIdx: Int, val rStart: Float, val rEnd: Float)

    // Meta Quest-style articulated hand bones (tapered segments + joint spheres + palm/knuckle bridge)
    private val questBones = listOf(
        // Thumb
        BoneSpec(0, 1, 0.015f, 0.013f),
        BoneSpec(1, 2, 0.013f, 0.011f),
        BoneSpec(2, 3, 0.011f, 0.0095f),
        BoneSpec(3, 4, 0.0095f, 0.008f),
        // Index
        BoneSpec(0, 5, 0.014f, 0.0115f),
        BoneSpec(5, 6, 0.0115f, 0.010f),
        BoneSpec(6, 7, 0.010f, 0.0085f),
        BoneSpec(7, 8, 0.0085f, 0.007f),
        // Middle
        BoneSpec(0, 9, 0.0145f, 0.012f),
        BoneSpec(9, 10, 0.012f, 0.0105f),
        BoneSpec(10, 11, 0.0105f, 0.009f),
        BoneSpec(11, 12, 0.009f, 0.0074f),
        // Ring
        BoneSpec(0, 13, 0.0135f, 0.011f),
        BoneSpec(13, 14, 0.011f, 0.0095f),
        BoneSpec(14, 15, 0.0095f, 0.008f),
        BoneSpec(15, 16, 0.008f, 0.0068f),
        // Pinky
        BoneSpec(0, 17, 0.0125f, 0.010f),
        BoneSpec(17, 18, 0.010f, 0.0085f),
        BoneSpec(18, 19, 0.0085f, 0.007f),
        BoneSpec(19, 20, 0.007f, 0.006f),
        // Palm & Knuckle bridge
        BoneSpec(5, 9, 0.0115f, 0.0115f),
        BoneSpec(9, 13, 0.0115f, 0.0105f),
        BoneSpec(13, 17, 0.0105f, 0.0095f),
        BoneSpec(1, 5, 0.0125f, 0.0115f)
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
                vec3 lightDir = normalize(vec3(0.35, 0.88, 0.32));
                float diff = max(dot(aNormal, lightDir), 0.48);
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
        val cyl = createUnitCylinderBuffer(12)
        cylinderBuffer = cyl.first
        cylinderVertexCount = cyl.second
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        if (width > 0) screenWidth = width
        if (height > 0) screenHeight = height
    }

    fun setStickInput(x: Float, y: Float) {
        stickX = x
        stickY = y
    }

    fun requestToggleCameraQuality() {
        onToggleCamQuality()
    }

    fun recenterCamera() {
        Matrix.invertM(recenterInverseMatrix, 0, headRotationMatrix, 0)
        headVelocity[0] = 0f
        headVelocity[1] = 0f
        headVelocity[2] = 0f
        headOffset[0] = 0f
        headOffset[1] = 0.25f
        headOffset[2] = 0f
    }

    fun updateHeadRotation(matrix: FloatArray) {
        if (!useGyro) return
        System.arraycopy(matrix, 0, headRotationMatrix, 0, 16)
        if (!hasInitialRecenter) {
            recenterCamera()
            hasInitialRecenter = true
        }
    }

    fun updateHeadAcceleration(accel: FloatArray, dt: Float) {
        if (!useAccelerometer) return
        for (i in 0..2) {
            headVelocity[i] = (headVelocity[i] + accel[i] * dt * 0.4f) * 0.85f
            headOffset[i] += headVelocity[i] * dt
        }
        headOffset[0] = (headOffset[0] * 0.92f).coerceIn(-0.6f, 0.6f)
        headOffset[1] = (0.25f + (headOffset[1] - 0.25f) * 0.92f).coerceIn(0.05f, 0.55f)
        headOffset[2] = (headOffset[2] * 0.92f).coerceIn(-0.6f, 0.6f)
    }

    fun updateHandTracking(state: HandTrackingState) {
        currentHand = state
    }

    fun triggerInstantSwordGrip(): Boolean {
        val activeHeadRot = getEffectiveHeadRotation()
        val invHeadRot = FloatArray(16)
        Matrix.transposeM(invHeadRot, 0, activeHeadRot, 0)
        val handState = currentHand
        val fallbackGrip = localToWorld(floatArrayOf(0.22f, -0.15f, -0.55f), invHeadRot)
        val targetPos = if (handState.isDetected) localToWorld(handState.palmPosition, invHeadRot) else fallbackGrip
        return physicsWorld.toggleInstantSwordGrip(targetPos)
    }

    private fun getEffectiveHeadRotation(): FloatArray {
        val out = FloatArray(16)
        if (!useGyro) {
            Matrix.setIdentityM(out, 0)
            return out
        }
        Matrix.multiplyMM(out, 0, headRotationMatrix, 0, recenterInverseMatrix, 0)
        return out
    }

    private fun getCurrentYawRadians(headRot: FloatArray): Float {
        val fx = -headRot[2]
        val fz = -headRot[10]
        return atan2(-fx.toDouble(), -fz.toDouble()).toFloat()
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = ((now - lastFrameTime) * 1e-9f).coerceIn(0.001f, 0.05f)
        lastFrameTime = now

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(shaderProgram)

        val effectiveHeadRot = getEffectiveHeadRotation()
        val invHeadRot = FloatArray(16)
        Matrix.transposeM(invHeadRot, 0, effectiveHeadRot, 0)

        val handState = currentHand
        val worldJoints = handState.landmarks3D.map { localToWorld(it, invHeadRot) }
        val palmWorld = localToWorld(handState.palmPosition, invHeadRot)
        val fallbackGripPos = localToWorld(floatArrayOf(0.22f, -0.15f, -0.55f), invHeadRot)

        physicsWorld.step(
            dt = dt,
            strafeInput = stickX,
            forwardInput = stickY,
            yawRadians = getCurrentYawRadians(effectiveHeadRot),
            handDetected = handState.isDetected,
            handLandmarksWorld = worldJoints,
            palmWorldPos = palmWorld,
            fallbackGripPos = fallbackGripPos,
            isGrabbing = handState.isGrabbing
        )

        val halfWidth = (screenWidth / 2).coerceAtLeast(1)
        val aspect = halfWidth.toFloat() / screenHeight.coerceAtLeast(1).toFloat()
        val ipd = 0.032f

        // Left Eye
        GLES30.glViewport(0, 0, halfWidth, screenHeight)
        renderEye(-ipd, aspect, effectiveHeadRot, worldJoints, handState)

        // Right Eye
        GLES30.glViewport(halfWidth, 0, halfWidth, screenHeight)
        renderEye(ipd, aspect, effectiveHeadRot, worldJoints, handState)
    }

    private fun renderEye(
        eyeOffsetX: Float,
        aspect: Float,
        effectiveHeadRot: FloatArray,
        worldJoints: List<FloatArray>,
        handState: HandTrackingState
    ) {
        val fovDeg = when (lensMode) {
            1 -> 95f // Wide
            2 -> 55f // Zoom
            else -> 75f // Normal
        }
        val projMatrix = FloatArray(16)
        Matrix.perspectiveM(projMatrix, 0, fovDeg, aspect, 0.05f, 30f)

        val eyeX = physicsWorld.walkX + headOffset[0]
        val eyeY = headOffset[1]
        val eyeZ = physicsWorld.walkZ + headOffset[2]

        val viewMatrix = FloatArray(16)
        Matrix.setIdentityM(viewMatrix, 0)
        Matrix.translateM(viewMatrix, 0, -eyeOffsetX, 0f, 0f)
        Matrix.multiplyMM(viewMatrix, 0, viewMatrix.copyOf(), 0, effectiveHeadRot, 0)
        Matrix.translateM(viewMatrix, 0, -eyeX, -eyeY, -eyeZ)

        val vpMatrix = FloatArray(16)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        // 1. Single Simple Floor Slab
        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(0f, physicsWorld.floorY - 0.03f, 0f),
            size = floatArrayOf(12f, 0.06f, 12f),
            color = floatArrayOf(0.32f, 0.32f, 0.34f)
        )

        // 2. Draw Physics Objects & Furniture (skip defeated dummies waiting for 10s respawn)
        for (body in physicsWorld.bodies) {
            if (body.isDefeated) continue
            drawPhysicsBodyShape(vpMatrix, body)
        }

        // 3. Draw Meta Quest-Style 3D Articulated Hand Model
        if (handState.isDetected && worldJoints.size == 21) {
            val questHandColor = if (physicsWorld.isSwordForeverGripped || handState.isGrabbing) {
                floatArrayOf(0.78f, 0.88f, 1.0f)
            } else {
                floatArrayOf(0.95f, 0.96f, 0.98f)
            }

            for (i in worldJoints.indices) {
                val r = if (i == 0) 0.020f else if (i % 4 == 0) 0.0085f else 0.0115f
                drawJointSphere(vpMatrix, worldJoints[i], r, questHandColor)
            }

            for (bone in questBones) {
                drawTaperedBone(
                    vpMatrix = vpMatrix,
                    p0 = worldJoints[bone.startIdx],
                    p1 = worldJoints[bone.endIdx],
                    r0 = bone.rStart,
                    r1 = bone.rEnd,
                    color = questHandColor
                )
            }
        }
    }

    private fun drawPhysicsBodyShape(vpMatrix: FloatArray, body: PhysicsBody) {
        val baseColor = if (body.isHeld || body.foreverGrip) {
            floatArrayOf(
                (body.category.color[0] + 0.14f).coerceAtMost(1f),
                (body.category.color[1] + 0.14f).coerceAtMost(1f),
                (body.category.color[2] + 0.14f).coerceAtMost(1f)
            )
        } else {
            body.category.color
        }

        when (body.category) {
            ObjectCategory.SWORD -> drawSwordShape(vpMatrix, body.pos, baseColor)
            ObjectCategory.HAMMER -> drawHammerShape(vpMatrix, body.pos, baseColor)
            ObjectCategory.TABLE, ObjectCategory.SIDE_TABLE -> drawTableShape(vpMatrix, body, baseColor)
            ObjectCategory.DUMMY -> drawDummyShape(vpMatrix, body, baseColor)
            else -> drawBox(vpMatrix, body.pos, body.category.size, baseColor)
        }
    }

    private fun drawDummyShape(vpMatrix: FloatArray, body: PhysicsBody, bodyColor: FloatArray) {
        val bottomY = body.pos[1] - body.halfExtents[1]
        val totalHeight = body.category.size[1]
        val headHeight = totalHeight * 0.24f
        val torsoHeight = totalHeight - headHeight - 0.04f

        // Torso
        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(body.pos[0], bottomY + torsoHeight * 0.5f, body.pos[2]),
            size = floatArrayOf(body.category.size[0], torsoHeight, body.category.size[2]),
            color = bodyColor
        )

        // Head above torso
        val headColor = floatArrayOf(0.92f, 0.78f, 0.62f)
        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(body.pos[0], bottomY + torsoHeight + 0.04f + headHeight * 0.5f, body.pos[2]),
            size = floatArrayOf(headHeight * 0.85f, headHeight, headHeight * 0.85f),
            color = headColor
        )
    }

    private fun drawSwordShape(vpMatrix: FloatArray, center: FloatArray, bladeColor: FloatArray) {
        val hiltColor = floatArrayOf(0.32f, 0.20f, 0.10f)
        val guardColor = floatArrayOf(0.76f, 0.62f, 0.24f)

        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(center[0], center[1], center[2] - 0.14f),
            size = floatArrayOf(0.055f, 0.022f, 0.66f),
            color = bladeColor
        )
        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(center[0], center[1], center[2] + 0.20f),
            size = floatArrayOf(0.22f, 0.045f, 0.045f),
            color = guardColor
        )
        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(center[0], center[1], center[2] + 0.34f),
            size = floatArrayOf(0.042f, 0.042f, 0.22f),
            color = hiltColor
        )
    }

    private fun drawHammerShape(vpMatrix: FloatArray, center: FloatArray, headColor: FloatArray) {
        val handleColor = floatArrayOf(0.45f, 0.28f, 0.14f)

        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(center[0], center[1] - 0.01f, center[2] + 0.04f),
            size = floatArrayOf(0.045f, 0.045f, 0.36f),
            color = handleColor
        )
        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(center[0], center[1] + 0.015f, center[2] - 0.14f),
            size = floatArrayOf(0.11f, 0.11f, 0.22f),
            color = headColor
        )
    }

    private fun drawTableShape(vpMatrix: FloatArray, body: PhysicsBody, color: FloatArray) {
        val width = body.category.size[0]
        val height = body.category.size[1]
        val depth = body.category.size[2]

        val bottomY = body.pos[1] - body.halfExtents[1]
        val topY = body.pos[1] + body.halfExtents[1]
        val slabThickness = (height * 0.16f).coerceIn(0.05f, 0.11f)
        val slabCenterY = topY - slabThickness * 0.5f

        drawBox(
            vpMatrix = vpMatrix,
            pos = floatArrayOf(body.pos[0], slabCenterY, body.pos[2]),
            size = floatArrayOf(width, slabThickness, depth),
            color = color
        )

        val legHeight = (slabCenterY - slabThickness * 0.5f - bottomY).coerceAtLeast(0.05f)
        val legCenterY = bottomY + legHeight * 0.5f
        val legThickness = (minOf(width, depth) * 0.11f).coerceIn(0.05f, 0.10f)
        val offsetX = (width * 0.5f - legThickness * 0.6f).coerceAtLeast(0.04f)
        val offsetZ = (depth * 0.5f - legThickness * 0.6f).coerceAtLeast(0.04f)

        val legColor = floatArrayOf(
            (color[0] * 0.82f).coerceIn(0f, 1f),
            (color[1] * 0.82f).coerceIn(0f, 1f),
            (color[2] * 0.82f).coerceIn(0f, 1f)
        )

        val corners = arrayOf(
            floatArrayOf(body.pos[0] - offsetX, legCenterY, body.pos[2] - offsetZ),
            floatArrayOf(body.pos[0] + offsetX, legCenterY, body.pos[2] - offsetZ),
            floatArrayOf(body.pos[0] - offsetX, legCenterY, body.pos[2] + offsetZ),
            floatArrayOf(body.pos[0] + offsetX, legCenterY, body.pos[2] + offsetZ)
        )
        for (cPos in corners) {
            drawBox(
                vpMatrix = vpMatrix,
                pos = cPos,
                size = floatArrayOf(legThickness, legHeight, legThickness),
                color = legColor
            )
        }
    }

    private fun localToWorld(localPos: FloatArray, invHeadRot: FloatArray): FloatArray {
        val vec = floatArrayOf(localPos[0], localPos[1], localPos[2], 1f)
        val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, invHeadRot, 0, vec, 0)
        return floatArrayOf(
            out[0] + physicsWorld.walkX + headOffset[0],
            out[1] + headOffset[1],
            out[2] + physicsWorld.walkZ + headOffset[2]
        )
    }

    private fun drawJointSphere(vpMatrix: FloatArray, pos: FloatArray, radius: Float, color: FloatArray) {
        val d = radius * 1.65f
        drawBox(vpMatrix, pos, floatArrayOf(d, d, d), color)
    }

    private fun drawTaperedBone(
        vpMatrix: FloatArray,
        p0: FloatArray,
        p1: FloatArray,
        r0: Float,
        r1: Float,
        color: FloatArray
    ) {
        val dx = p1[0] - p0[0]
        val dy = p1[1] - p0[1]
        val dz = p1[2] - p0[2]
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 0.0001f) return

        val avgRadius = (r0 + r1) * 0.5f
        val ux = dx / len
        val uy = dy / len
        val uz = dz / len

        val rotMatrix = FloatArray(16)
        Matrix.setIdentityM(rotMatrix, 0)
        val dot = uy.coerceIn(-1f, 1f)
        val angleDeg = Math.toDegrees(acos(dot.toDouble())).toFloat()
        if (angleDeg > 0.01f) {
            var ax = uz
            var ay = 0f
            var az = -ux
            val aLen = sqrt(ax * ax + ay * ay + az * az)
            if (aLen > 0.0001f) {
                ax /= aLen
                az /= aLen
                Matrix.rotateM(rotMatrix, 0, angleDeg, ax, ay, az)
            }
        }

        val modelMatrix = FloatArray(16)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, p0[0], p0[1], p0[2])
        Matrix.multiplyMM(modelMatrix, 0, modelMatrix.copyOf(), 0, rotMatrix, 0)
        Matrix.scaleM(modelMatrix, 0, avgRadius, len, avgRadius)

        val mvpMatrix = FloatArray(16)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        val mvpHandle = GLES30.glGetUniformLocation(shaderProgram, "uMVPMatrix")
        val colorHandle = GLES30.glGetUniformLocation(shaderProgram, "uColor")

        GLES30.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES30.glUniform3fv(colorHandle, 1, color, 0)

        cylinderBuffer.position(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, cylinderBuffer)
        GLES30.glEnableVertexAttribArray(0)

        cylinderBuffer.position(3)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, cylinderBuffer)
        GLES30.glEnableVertexAttribArray(1)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, cylinderVertexCount)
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

    private fun createUnitCylinderBuffer(segments: Int): Pair<FloatBuffer, Int> {
        val data = mutableListOf<Float>()
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segments).toFloat()
            val x0 = cos(a0)
            val z0 = sin(a0)
            val x1 = cos(a1)
            val z1 = sin(a1)

            data.addAll(listOf(x0, 0f, z0, x0, 0f, z0, x1, 0f, z1, x1, 0f, z1, x1, 1f, z1, x1, 0f, z1))
            data.addAll(listOf(x0, 0f, z0, x0, 0f, z0, x1, 1f, z1, x1, 0f, z1, x0, 1f, z0, x0, 0f, z0))
        }
        val arr = data.toFloatArray()
        val buf = ByteBuffer.allocateDirect(arr.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(arr)
                position(0)
            }
        return buf to (arr.size / 6)
    }

    private fun createUnitCubeBuffer(): FloatBuffer {
        val vertices = floatArrayOf(
            // Front
            -0.5f, -0.5f, 0.5f,  0f, 0f, 1f,   0.5f, -0.5f, 0.5f,  0f, 0f, 1f,   0.5f,  0.5f, 0.5f,  0f, 0f, 1f,
            -0.5f, -0.5f, 0.5f,  0f, 0f, 1f,   0.5f,  0.5f, 0.5f,  0f, 0f, 1f,  -0.5f,  0.5f, 0.5f,  0f, 0f, 1f,
            // Back
            -0.5f, -0.5f, -0.5f,  0f, 0f, -1f,  -0.5f,  0.5f, -0.5f,  0f, 0f, -1f,   0.5f,  0.5f, -0.5f,  0f, 0f, -1f,
            -0.5f, -0.5f, -0.5f,  0f, 0f, -1f,   0.5f,  0.5f, -0.5f,  0f, 0f, -1f,   0.5f, -0.5f, -0.5f,  0f, 0f, -1f,
            // Left
            -0.5f, -0.5f, -0.5f, -1f, 0f, 0f,  -0.5f, -0.5f,  0.5f, -1f, 0f, 0f,  -0.5f,  0.5f,  0.5f, -1f, 0f, 0f,
            -0.5f, -0.5f, -0.5f, -1f, 0f, 0f,  -0.5f,  0.5f,  0.5f, -1f, 0f, 0f,  -0.5f,  0.5f, -0.5f, -1f, 0f, 0f,
            // Right
             0.5f, -0.5f, -0.5f,  1f, 0f, 0f,   0.5f,  0.5f, -0.5f,  1f, 0f, 0f,   0.5f,  0.5f,  0.5f,  1f, 0f, 0f,
             0.5f, -0.5f, -0.5f,  1f, 0f, 0f,   0.5f,  0.5f,  0.5f,  1f, 0f, 0f,   0.5f, -0.5f,  0.5f,  1f, 0f, 0f,
            // Top
            -0.5f,  0.5f, -0.5f,  0f, 1f, 0f,  -0.5f,  0.5f,  0.5f,  0f, 1f, 0f,   0.5f,  0.5f,  0.5f,  0f, 1f, 0f,
            -0.5f,  0.5f, -0.5f,  0f, 1f, 0f,   0.5f,  0.5f,  0.5f,  0f, 1f, 0f,   0.5f,  0.5f, -0.5f,  0f, 1f, 0f,
            // Bottom
            -0.5f, -0.5f, -0.5f,  0f, -1f, 0f,   0.5f, -0.5f, -0.5f,  0f, -1f, 0f,   0.5f, -0.5f,  0.5f,  0f, -1f, 0f,
            -0.5f, -0.5f, -0.5f,  0f, -1f, 0f,   0.5f, -0.5f,  0.5f,  0f, -1f, 0f,  -0.5f, -0.5f,  0.5f,  0f, -1f, 0f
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
