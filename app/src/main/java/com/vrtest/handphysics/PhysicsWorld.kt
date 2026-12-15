package com.vrtest.handphysics

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class ObjectCategory(
    val label: String,
    val size: FloatArray,
    val color: FloatArray,
    val mass: Float,
    val isStaticSolid: Boolean = false,
    val isHoldable: Boolean = false
) {
    // Furniture
    SOFA("Sofa", floatArrayOf(1.6f, 0.7f, 0.8f), floatArrayOf(0.65f, 0.25f, 0.25f), 25f, isStaticSolid = true, isHoldable = false),
    TABLE("Table", floatArrayOf(1.2f, 0.65f, 0.7f), floatArrayOf(0.55f, 0.35f, 0.15f), 15f, isStaticSolid = true, isHoldable = false),
    SIDE_TABLE("Side Table", floatArrayOf(0.65f, 0.55f, 0.65f), floatArrayOf(0.50f, 0.32f, 0.16f), 10f, isStaticSolid = true, isHoldable = false),
    CHAIR("Chair", floatArrayOf(0.5f, 0.8f, 0.5f), floatArrayOf(0.45f, 0.30f, 0.15f), 6f, isStaticSolid = false, isHoldable = false),
    BOOKSHELF("Bookshelf", floatArrayOf(0.8f, 1.7f, 0.35f), floatArrayOf(0.40f, 0.25f, 0.12f), 20f, isStaticSolid = true, isHoldable = false),

    // Holdable Weapons & Tools (Swords & Hammer)
    SWORD("Sword", floatArrayOf(0.08f, 0.08f, 0.95f), floatArrayOf(0.88f, 0.90f, 0.94f), 2.0f, isStaticSolid = false, isHoldable = true),
    HAMMER("Hammer", floatArrayOf(0.14f, 0.12f, 0.45f), floatArrayOf(0.60f, 0.64f, 0.70f), 2.4f, isStaticSolid = false, isHoldable = true),

    // Items & Objects
    CRATE("Wood Crate", floatArrayOf(0.4f, 0.4f, 0.4f), floatArrayOf(0.75f, 0.55f, 0.25f), 3f, isStaticSolid = false, isHoldable = true),
    BARREL("Metal Barrel", floatArrayOf(0.38f, 0.6f, 0.38f), floatArrayOf(0.20f, 0.45f, 0.70f), 5f, isStaticSolid = false, isHoldable = false),
    BALL("Physics Sphere", floatArrayOf(0.25f, 0.25f, 0.25f), floatArrayOf(0.90f, 0.30f, 0.10f), 1.2f, isStaticSolid = false, isHoldable = true),
    LAMP("Desk Lamp", floatArrayOf(0.22f, 0.45f, 0.22f), floatArrayOf(0.95f, 0.85f, 0.30f), 1.5f, isStaticSolid = false, isHoldable = true)
}

class PhysicsBody(
    val category: ObjectCategory,
    val pos: FloatArray,
    val vel: FloatArray = floatArrayOf(0f, 0f, 0f),
    var isHeld: Boolean = false,
    var foreverGrip: Boolean = false
) {
    val halfExtents = floatArrayOf(category.size[0] / 2f, category.size[1] / 2f, category.size[2] / 2f)
    val isHoldable: Boolean
        get() = category.isHoldable
}

class PhysicsWorld {
    val bodies = mutableListOf<PhysicsBody>()

    val floorY: Float = -1.0f
    var walkX: Float = 0f
    var walkZ: Float = 0f
    var walkSpeed: Float = 2.6f
    val playerRadius: Float = 0.32f

    var isSwordForeverGripped: Boolean = false
        private set

    private var controllerGrabActive: Boolean = false
    private var prevHandWorldPos = floatArrayOf(0f, 0f, 0f)
    private var handVelocity = floatArrayOf(0f, 0f, 0f)
    private var grabbedBody: PhysicsBody? = null

    init {
        spawnInitialRoom()
    }

    fun setControllerGrab(active: Boolean) {
        controllerGrabActive = active
    }

    fun spawnInitialRoom() {
        bodies.clear()
        walkX = 0f
        walkZ = 0f
        isSwordForeverGripped = false
        controllerGrabActive = false
        grabbedBody = null

        // Side table on your right with a sword and hammer resting on top
        val sideTableTopY = floorY + ObjectCategory.SIDE_TABLE.size[1]
        bodies.add(
            PhysicsBody(
                ObjectCategory.SIDE_TABLE,
                floatArrayOf(0.85f, floorY + ObjectCategory.SIDE_TABLE.size[1] / 2f, -0.95f)
            )
        )
        bodies.add(
            PhysicsBody(
                category = ObjectCategory.SWORD,
                pos = floatArrayOf(0.72f, sideTableTopY + ObjectCategory.SWORD.size[1] / 2f, -0.95f)
            )
        )
        bodies.add(
            PhysicsBody(
                category = ObjectCategory.HAMMER,
                pos = floatArrayOf(1.02f, sideTableTopY + ObjectCategory.HAMMER.size[1] / 2f, -0.95f)
            )
        )

        // Main room props + an extra sword on the table
        val tableTopY = floorY + ObjectCategory.TABLE.size[1]
        bodies.add(PhysicsBody(ObjectCategory.SOFA, floatArrayOf(0f, floorY + ObjectCategory.SOFA.size[1] / 2f, -2.5f)))
        bodies.add(PhysicsBody(ObjectCategory.TABLE, floatArrayOf(0f, floorY + ObjectCategory.TABLE.size[1] / 2f, -1.5f)))
        bodies.add(PhysicsBody(ObjectCategory.CHAIR, floatArrayOf(-1.1f, floorY + ObjectCategory.CHAIR.size[1] / 2f, -1.6f)))
        bodies.add(PhysicsBody(ObjectCategory.BOOKSHELF, floatArrayOf(1.8f, floorY + ObjectCategory.BOOKSHELF.size[1] / 2f, -2.2f)))
        bodies.add(PhysicsBody(ObjectCategory.CRATE, floatArrayOf(-0.25f, floorY + ObjectCategory.CRATE.size[1] / 2f, -1.5f)))
        bodies.add(PhysicsBody(ObjectCategory.BALL, floatArrayOf(0.25f, floorY + ObjectCategory.BALL.size[1] / 2f, -1.5f)))
        bodies.add(PhysicsBody(ObjectCategory.LAMP, floatArrayOf(0.0f, floorY + ObjectCategory.LAMP.size[1] / 2f, -1.5f)))
        bodies.add(
            PhysicsBody(
                category = ObjectCategory.SWORD,
                pos = floatArrayOf(0.0f, tableTopY + ObjectCategory.SWORD.size[1] / 2f, -1.35f)
            )
        )
    }

    fun toggleInstantSwordGrip(fallbackGripPos: FloatArray): Boolean {
        val sword = bodies.firstOrNull { it.category == ObjectCategory.SWORD && it.isHoldable }
            ?: PhysicsBody(ObjectCategory.SWORD, fallbackGripPos.copyOf()).also { bodies.add(it) }

        isSwordForeverGripped = !isSwordForeverGripped
        if (isSwordForeverGripped) {
            grabbedBody?.isHeld = false
            grabbedBody = sword
            sword.isHeld = true
            sword.foreverGrip = true
            sword.vel[0] = 0f
            sword.vel[1] = 0f
            sword.vel[2] = 0f
        } else {
            sword.foreverGrip = false
            sword.isHeld = false
            if (grabbedBody == sword) grabbedBody = null
        }
        return isSwordForeverGripped
    }

    fun step(
        dt: Float,
        strafeInput: Float,
        forwardInput: Float,
        yawRadians: Float,
        handDetected: Boolean,
        handLandmarksWorld: List<FloatArray>,
        palmWorldPos: FloatArray,
        fallbackGripPos: FloatArray,
        isGrabbing: Boolean
    ) {
        val safeDt = min(dt, 0.05f)

        // 1. Left-stick analog walking relative to current yaw
        val moveForward = -forwardInput
        val moveRight = strafeInput
        if (moveForward != 0f || moveRight != 0f) {
            val fwdX = -sin(yawRadians)
            val fwdZ = -cos(yawRadians)
            val rightX = cos(yawRadians)
            val rightZ = -sin(yawRadians)

            walkX += (fwdX * moveForward + rightX * moveRight) * walkSpeed * safeDt
            walkZ += (fwdZ * moveForward + rightZ * moveRight) * walkSpeed * safeDt
            walkX = walkX.coerceIn(-3.8f, 3.8f)
            walkZ = walkZ.coerceIn(-3.8f, 3.8f)
        }

        // Resolve player solid collisions against solid objects
        resolvePlayerSolidCollisions()

        // Collide hand against floor & solid objects
        resolveHandSolidCollisions(
            handDetected = handDetected,
            handLandmarksWorld = handLandmarksWorld,
            palmWorldPos = palmWorldPos
        )

        // Active anchor: real tracked hand when visible, fallback in-front grip anchor when camera misses
        val activeGripPos = if (handDetected) palmWorldPos else fallbackGripPos

        if (handDetected && safeDt > 0.0001f) {
            val vx = (palmWorldPos[0] - prevHandWorldPos[0]) / safeDt
            val vy = (palmWorldPos[1] - prevHandWorldPos[1]) / safeDt
            val vz = (palmWorldPos[2] - prevHandWorldPos[2]) / safeDt
            handVelocity[0] = handVelocity[0] * 0.4f + vx * 0.6f
            handVelocity[1] = handVelocity[1] * 0.4f + vy * 0.6f
            handVelocity[2] = handVelocity[2] * 0.4f + vz * 0.6f
            prevHandWorldPos = palmWorldPos.copyOf()
        }

        // 2. Forever-Grip vs Gesture / Controller Grab & Throw (holdable items only)
        val lockedSword = bodies.firstOrNull { it.category == ObjectCategory.SWORD && it.foreverGrip && it.isHoldable }
        if (lockedSword != null) {
            lockedSword.isHeld = true
            lockedSword.pos[0] = activeGripPos[0]
            lockedSword.pos[1] = activeGripPos[1]
            lockedSword.pos[2] = activeGripPos[2]
            lockedSword.vel[0] = 0f
            lockedSword.vel[1] = 0f
            lockedSword.vel[2] = 0f
        }

        val wantsGrab = (handDetected && isGrabbing) || controllerGrabActive

        if (wantsGrab) {
            if (grabbedBody == null) {
                var closest: PhysicsBody? = null
                var minDist = 0.75f
                for (b in bodies) {
                    if (!b.isHoldable) continue
                    val d = distance(activeGripPos, b.pos)
                    if (d < minDist) {
                        minDist = d
                        closest = b
                    }
                }
                if (closest != null) {
                    grabbedBody = closest
                    closest.isHeld = true
                }
            }
            grabbedBody?.let { held ->
                if (held.isHoldable && !held.foreverGrip) {
                    held.pos[0] = activeGripPos[0]
                    held.pos[1] = activeGripPos[1]
                    held.pos[2] = activeGripPos[2]
                    held.vel[0] = 0f
                    held.vel[1] = 0f
                    held.vel[2] = 0f
                }
            }
        } else {
            grabbedBody?.let { released ->
                if (!released.foreverGrip) {
                    released.isHeld = false
                    val throwBoost = 1.65f
                    released.vel[0] = handVelocity[0] * throwBoost
                    released.vel[1] = handVelocity[1] * throwBoost + 1.2f
                    released.vel[2] = handVelocity[2] * throwBoost
                    grabbedBody = null
                }
            }
        }

        // 3. Gravity & Floor/Wall Collisions for dynamic bodies
        for (b in bodies) {
            if (b.isHeld || b.foreverGrip) continue

            if (!b.category.isStaticSolid) {
                b.vel[1] -= 9.81f * safeDt
                b.pos[0] += b.vel[0] * safeDt
                b.pos[1] += b.vel[1] * safeDt
                b.pos[2] += b.vel[2] * safeDt
            }

            if (b.pos[1] - b.halfExtents[1] < floorY) {
                b.pos[1] = floorY + b.halfExtents[1]
                b.vel[1] = -b.vel[1] * 0.35f
                b.vel[0] *= 0.82f
                b.vel[2] *= 0.82f
            }

            val bound = 4.0f
            if (abs(b.pos[0]) > bound) {
                b.pos[0] = bound * if (b.pos[0] > 0) 1f else -1f
                b.vel[0] *= -0.5f
            }
            if (abs(b.pos[2]) > bound) {
                b.pos[2] = bound * if (b.pos[2] > 0) 1f else -1f
                b.vel[2] *= -0.5f
            }
        }

        // 4. Solid Object-to-Object Collisions
        for (i in bodies.indices) {
            for (j in i + 1 until bodies.size) {
                resolveAABBCollision(bodies[i], bodies[j])
            }
        }
    }

    fun resolveHandSolidCollisions(
        handDetected: Boolean,
        handLandmarksWorld: List<FloatArray>,
        palmWorldPos: FloatArray,
        handRadius: Float = 0.045f
    ) {
        if (!handDetected) return

        // Clamp palm & all 21 joints above the floor slab
        if (palmWorldPos[1] - handRadius < floorY) {
            palmWorldPos[1] = floorY + handRadius
        }
        for (pt in handLandmarksWorld) {
            if (pt[1] - (handRadius * 0.5f) < floorY) {
                pt[1] = floorY + (handRadius * 0.5f)
            }
        }

        // Collide hand probes (palm + fingertips) against solid boxes
        val probes = buildList {
            add(palmWorldPos)
            for (idx in listOf(4, 8, 12, 16, 20)) {
                if (idx < handLandmarksWorld.size) add(handLandmarksWorld[idx])
            }
        }

        for (probe in probes) {
            for (b in bodies) {
                if (b.isHeld || b.foreverGrip) continue

                val minX = b.pos[0] - b.halfExtents[0]
                val maxX = b.pos[0] + b.halfExtents[0]
                val minY = b.pos[1] - b.halfExtents[1]
                val maxY = b.pos[1] + b.halfExtents[1]
                val minZ = b.pos[2] - b.halfExtents[2]
                val maxZ = b.pos[2] + b.halfExtents[2]

                val closestX = probe[0].coerceIn(minX, maxX)
                val closestY = probe[1].coerceIn(minY, maxY)
                val closestZ = probe[2].coerceIn(minZ, maxZ)

                val dx = probe[0] - closestX
                val dy = probe[1] - closestY
                val dz = probe[2] - closestZ
                val distSq = dx * dx + dy * dy + dz * dz

                if (distSq < handRadius * handRadius) {
                    val dist = sqrt(distSq).coerceAtLeast(0.0001f)
                    val overlap = handRadius - dist
                    val nx = dx / dist
                    val ny = dy / dist
                    val nz = dz / dist

                    probe[0] += nx * overlap
                    probe[1] += ny * overlap
                    probe[2] += nz * overlap

                    if (!b.category.isStaticSolid) {
                        val pushFactor = (6.0f / b.category.mass.coerceAtLeast(1f)).coerceAtMost(4.0f)
                        b.vel[0] -= nx * overlap * pushFactor * 18f
                        b.vel[1] -= ny * overlap * pushFactor * 12f
                        b.vel[2] -= nz * overlap * pushFactor * 18f
                    }
                }
            }
        }
    }

    private fun resolvePlayerSolidCollisions() {
        for (b in bodies) {
            val minX = b.pos[0] - b.halfExtents[0]
            val maxX = b.pos[0] + b.halfExtents[0]
            val minZ = b.pos[2] - b.halfExtents[2]
            val maxZ = b.pos[2] + b.halfExtents[2]

            if (b.pos[1] + b.halfExtents[1] < floorY + 0.35f) continue

            val closestX = walkX.coerceIn(minX, maxX)
            val closestZ = walkZ.coerceIn(minZ, maxZ)

            val dx = walkX - closestX
            val dz = walkZ - closestZ
            val distSq = dx * dx + dz * dz

            if (distSq < playerRadius * playerRadius) {
                val dist = sqrt(distSq).coerceAtLeast(0.0001f)
                val overlap = playerRadius - dist
                val nx = dx / dist
                val nz = dz / dist

                walkX += nx * overlap
                walkZ += nz * overlap

                if (!b.category.isStaticSolid && !b.isHeld && !b.foreverGrip) {
                    b.vel[0] -= nx * overlap * 10f
                    b.vel[2] -= nz * overlap * 10f
                }
            }
        }
    }

    private fun resolveAABBCollision(a: PhysicsBody, b: PhysicsBody) {
        if (a.isHeld || b.isHeld || a.foreverGrip || b.foreverGrip) return
        if (a.category.isStaticSolid && b.category.isStaticSolid) return

        val dx = b.pos[0] - a.pos[0]
        val dy = b.pos[1] - a.pos[1]
        val dz = b.pos[2] - a.pos[2]

        val ox = (a.halfExtents[0] + b.halfExtents[0]) - abs(dx)
        val oy = (a.halfExtents[1] + b.halfExtents[1]) - abs(dy)
        val oz = (a.halfExtents[2] + b.halfExtents[2]) - abs(dz)

        if (ox > 0 && oy > 0 && oz > 0) {
            val minOverlap = min(ox, min(oy, oz))
            val ratioA = when {
                a.category.isStaticSolid -> 0f
                b.category.isStaticSolid -> 1f
                else -> b.category.mass / (a.category.mass + b.category.mass)
            }
            val ratioB = when {
                b.category.isStaticSolid -> 0f
                a.category.isStaticSolid -> 1f
                else -> a.category.mass / (a.category.mass + b.category.mass)
            }

            when (minOverlap) {
                ox -> {
                    val sign = if (dx >= 0) 1f else -1f
                    a.pos[0] -= ox * ratioA * sign
                    b.pos[0] += ox * ratioB * sign
                    if (!a.category.isStaticSolid && !b.category.isStaticSolid) {
                        val avgVx = (a.vel[0] + b.vel[0]) * 0.5f
                        a.vel[0] = avgVx
                        b.vel[0] = avgVx
                    }
                }
                oy -> {
                    val sign = if (dy >= 0) 1f else -1f
                    a.pos[1] -= oy * ratioA * sign
                    b.pos[1] += oy * ratioB * sign
                    if (!a.category.isStaticSolid) a.vel[1] = 0f
                    if (!b.category.isStaticSolid) b.vel[1] = 0f
                }
                oz -> {
                    val sign = if (dz >= 0) 1f else -1f
                    a.pos[2] -= oz * ratioA * sign
                    b.pos[2] += oz * ratioB * sign
                    if (!a.category.isStaticSolid && !b.category.isStaticSolid) {
                        val avgVz = (a.vel[2] + b.vel[2]) * 0.5f
                        a.vel[2] = avgVz
                        b.vel[2] = avgVz
                    }
                }
            }
        }
    }

    private fun distance(a: FloatArray, b: FloatArray): Float {
        return sqrt(
            (a[0] - b[0]) * (a[0] - b[0]) +
                (a[1] - b[1]) * (a[1] - b[1]) +
                (a[2] - b[2]) * (a[2] - b[2])
        )
    }
}
