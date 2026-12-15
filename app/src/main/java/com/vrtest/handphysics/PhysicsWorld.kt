package com.vrtest.handphysics

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

enum class ObjectCategory(val label: String, val size: FloatArray, val color: FloatArray, val mass: Float) {
    // Furniture
    SOFA("Sofa", floatArrayOf(1.6f, 0.7f, 0.8f), floatArrayOf(0.65f, 0.25f, 0.25f), 25f),
    TABLE("Table", floatArrayOf(1.2f, 0.65f, 0.7f), floatArrayOf(0.55f, 0.35f, 0.15f), 15f),
    SIDE_TABLE("Side Table", floatArrayOf(0.65f, 0.55f, 0.65f), floatArrayOf(0.50f, 0.32f, 0.16f), 10f),
    CHAIR("Chair", floatArrayOf(0.5f, 0.8f, 0.5f), floatArrayOf(0.45f, 0.30f, 0.15f), 6f),
    BOOKSHELF("Bookshelf", floatArrayOf(0.8f, 1.7f, 0.35f), floatArrayOf(0.40f, 0.25f, 0.12f), 20f),
    // Items & Objects
    SWORD("Sword", floatArrayOf(0.08f, 0.08f, 0.95f), floatArrayOf(0.85f, 0.88f, 0.92f), 2.0f),
    CRATE("Wood Crate", floatArrayOf(0.4f, 0.4f, 0.4f), floatArrayOf(0.75f, 0.55f, 0.25f), 3f),
    BARREL("Metal Barrel", floatArrayOf(0.38f, 0.6f, 0.38f), floatArrayOf(0.20f, 0.45f, 0.70f), 5f),
    BALL("Physics Sphere", floatArrayOf(0.25f, 0.25f, 0.25f), floatArrayOf(0.90f, 0.30f, 0.10f), 1.2f),
    LAMP("Desk Lamp", floatArrayOf(0.22f, 0.45f, 0.22f), floatArrayOf(0.95f, 0.85f, 0.30f), 1.5f)
}

class PhysicsBody(
    val category: ObjectCategory,
    val pos: FloatArray,
    val vel: FloatArray = floatArrayOf(0f, 0f, 0f),
    var isHeld: Boolean = false,
    var foreverGrip: Boolean = false
) {
    val halfExtents = floatArrayOf(category.size[0] / 2f, category.size[1] / 2f, category.size[2] / 2f)
}

enum class MenuAction {
    TOGGLE_CAM_QUALITY,
    SELECT_FURNITURE,
    SELECT_ITEMS,
    SELECT_OBJECTS,
    CLEAR_ALL
}

class FloatingMenuBlock(
    val action: MenuAction,
    val pos: FloatArray,
    val size: Float = 0.24f,
    val color: FloatArray
) {
    var cooldown = 0f
}

class PhysicsWorld(private val onToggleCamQuality: () -> Unit) {
    val bodies = mutableListOf<PhysicsBody>()
    val menuBlocks = mutableListOf<FloatingMenuBlock>()

    var activeSpawnCategory: ObjectCategory = ObjectCategory.SWORD
    var isSwordForeverGripped: Boolean = false
        private set

    private var spawnCooldown = 0f
    private var prevHandWorldPos = floatArrayOf(0f, 0f, 0f)
    private var handVelocity = floatArrayOf(0f, 0f, 0f)
    private var grabbedBody: PhysicsBody? = null

    init {
        setupScatteredMenu()
        spawnInitialRoom()
    }

    private fun setupScatteredMenu() {
        menuBlocks.add(FloatingMenuBlock(MenuAction.TOGGLE_CAM_QUALITY, floatArrayOf(-0.85f, 0.35f, -1.1f), 0.24f, floatArrayOf(0.1f, 0.8f, 0.9f)))
        menuBlocks.add(FloatingMenuBlock(MenuAction.SELECT_FURNITURE, floatArrayOf(0.85f, 0.35f, -1.1f), 0.24f, floatArrayOf(0.8f, 0.4f, 0.1f)))
        menuBlocks.add(FloatingMenuBlock(MenuAction.SELECT_ITEMS, floatArrayOf(1.2f, -0.1f, 0.2f), 0.24f, floatArrayOf(0.2f, 0.85f, 0.3f)))
        menuBlocks.add(FloatingMenuBlock(MenuAction.SELECT_OBJECTS, floatArrayOf(-1.2f, -0.1f, 0.2f), 0.24f, floatArrayOf(0.85f, 0.2f, 0.8f)))
        menuBlocks.add(FloatingMenuBlock(MenuAction.CLEAR_ALL, floatArrayOf(0f, 0.55f, 1.25f), 0.24f, floatArrayOf(0.95f, 0.15f, 0.15f)))
    }

    fun spawnInitialRoom() {
        bodies.clear()
        isSwordForeverGripped = false
        grabbedBody = null

        // Side table on your right with a sword resting on top
        val sideTableTopY = -1.0f + ObjectCategory.SIDE_TABLE.size[1]
        bodies.add(PhysicsBody(ObjectCategory.SIDE_TABLE, floatArrayOf(0.85f, -1.0f + ObjectCategory.SIDE_TABLE.size[1] / 2f, -0.95f)))
        bodies.add(
            PhysicsBody(
                category = ObjectCategory.SWORD,
                pos = floatArrayOf(0.85f, sideTableTopY + ObjectCategory.SWORD.size[1] / 2f, -0.95f)
            )
        )

        // Main room props
        bodies.add(PhysicsBody(ObjectCategory.SOFA, floatArrayOf(0f, -0.65f, -2.5f)))
        bodies.add(PhysicsBody(ObjectCategory.TABLE, floatArrayOf(0f, -0.675f, -1.5f)))
        bodies.add(PhysicsBody(ObjectCategory.CHAIR, floatArrayOf(-1.1f, -0.6f, -1.6f)))
        bodies.add(PhysicsBody(ObjectCategory.BOOKSHELF, floatArrayOf(1.8f, -0.15f, -2.2f)))
        bodies.add(PhysicsBody(ObjectCategory.CRATE, floatArrayOf(-0.25f, -0.15f, -1.5f)))
        bodies.add(PhysicsBody(ObjectCategory.BALL, floatArrayOf(0.25f, -0.2f, -1.5f)))
        bodies.add(PhysicsBody(ObjectCategory.LAMP, floatArrayOf(0.0f, -0.12f, -1.5f)))
    }

    /**
     * Instant controller trigger: toggles locking the sword to the hand/grip forever
     * (surviving camera tracking drops until toggled off).
     */
    fun toggleInstantSwordGrip(fallbackGripPos: FloatArray): Boolean {
        val sword = bodies.firstOrNull { it.category == ObjectCategory.SWORD }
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
        handDetected: Boolean,
        palmWorldPos: FloatArray,
        fallbackGripPos: FloatArray,
        indexTipWorldPos: FloatArray,
        lookDir: FloatArray,
        isGrabbing: Boolean,
        isPointing: Boolean
    ) {
        val safeDt = min(dt, 0.05f)
        if (spawnCooldown > 0f) spawnCooldown -= safeDt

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

        // 1. Scattered 3D Menu Touch
        for (block in menuBlocks) {
            if (block.cooldown > 0f) block.cooldown -= safeDt
            if (handDetected && block.cooldown <= 0f) {
                if (distance(indexTipWorldPos, block.pos) < block.size * 1.2f ||
                    distance(palmWorldPos, block.pos) < block.size * 1.2f
                ) {
                    block.cooldown = 1.0f
                    handleMenuBlockHit(block.action)
                }
            }
        }

        // 2. Point Gesture Spawner
        if (handDetected && isPointing && !isGrabbing && spawnCooldown <= 0f) {
            spawnCooldown = 0.65f
            val spawnPos = floatArrayOf(
                indexTipWorldPos[0] + lookDir[0] * 0.5f,
                indexTipWorldPos[1] + lookDir[1] * 0.5f,
                indexTipWorldPos[2] + lookDir[2] * 0.5f
            )
            val newBody = PhysicsBody(activeSpawnCategory, spawnPos)
            newBody.vel[0] = lookDir[0] * 1.5f
            newBody.vel[1] = 1.2f
            newBody.vel[2] = lookDir[2] * 1.5f
            bodies.add(newBody)
            if (bodies.size > 40) bodies.removeAt(0)
        }

        // 3. Forever-Grip vs Normal Gesture Grab/Throw
        val lockedSword = bodies.firstOrNull { it.category == ObjectCategory.SWORD && it.foreverGrip }
        if (lockedSword != null) {
            lockedSword.isHeld = true
            lockedSword.pos[0] = activeGripPos[0]
            lockedSword.pos[1] = activeGripPos[1]
            lockedSword.pos[2] = activeGripPos[2]
            lockedSword.vel[0] = 0f
            lockedSword.vel[1] = 0f
            lockedSword.vel[2] = 0f
        }

        if (handDetected && isGrabbing) {
            if (grabbedBody == null) {
                var closest: PhysicsBody? = null
                var minDist = 0.65f
                for (b in bodies) {
                    val d = distance(palmWorldPos, b.pos)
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
                if (!held.foreverGrip) {
                    held.pos[0] = palmWorldPos[0]
                    held.pos[1] = palmWorldPos[1]
                    held.pos[2] = palmWorldPos[2]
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

        // 4. Gravity & Floor/Wall Collisions
        val floorY = -1.0f
        for (b in bodies) {
            if (b.isHeld || b.foreverGrip) continue

            b.vel[1] -= 9.81f * safeDt
            b.pos[0] += b.vel[0] * safeDt
            b.pos[1] += b.vel[1] * safeDt
            b.pos[2] += b.vel[2] * safeDt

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

        // 5. Object-to-Object Collisions
        for (i in bodies.indices) {
            for (j in i + 1 until bodies.size) {
                resolveAABBCollision(bodies[i], bodies[j])
            }
        }
    }

    private fun resolveAABBCollision(a: PhysicsBody, b: PhysicsBody) {
        if (a.isHeld || b.isHeld || a.foreverGrip || b.foreverGrip) return
        val dx = b.pos[0] - a.pos[0]
        val dy = b.pos[1] - a.pos[1]
        val dz = b.pos[2] - a.pos[2]

        val ox = (a.halfExtents[0] + b.halfExtents[0]) - abs(dx)
        val oy = (a.halfExtents[1] + b.halfExtents[1]) - abs(dy)
        val oz = (a.halfExtents[2] + b.halfExtents[2]) - abs(dz)

        if (ox > 0 && oy > 0 && oz > 0) {
            val minOverlap = min(ox, min(oy, oz))
            val totalMass = a.category.mass + b.category.mass
            val ratioA = b.category.mass / totalMass
            val ratioB = a.category.mass / totalMass

            when (minOverlap) {
                ox -> {
                    val sign = if (dx >= 0) 1f else -1f
                    a.pos[0] -= ox * ratioA * sign
                    b.pos[0] += ox * ratioB * sign
                    val avgVx = (a.vel[0] + b.vel[0]) * 0.5f
                    a.vel[0] = avgVx
                    b.vel[0] = avgVx
                }
                oy -> {
                    val sign = if (dy >= 0) 1f else -1f
                    a.pos[1] -= oy * ratioA * sign
                    b.pos[1] += oy * ratioB * sign
                    a.vel[1] = 0f
                    b.vel[1] = 0f
                }
                oz -> {
                    val sign = if (dz >= 0) 1f else -1f
                    a.pos[2] -= oz * ratioA * sign
                    b.pos[2] += oz * ratioB * sign
                    val avgVz = (a.vel[2] + b.vel[2]) * 0.5f
                    a.vel[2] = avgVz
                    b.vel[2] = avgVz
                }
            }
        }
    }

    private fun handleMenuBlockHit(action: MenuAction) {
        when (action) {
            MenuAction.TOGGLE_CAM_QUALITY -> onToggleCamQuality()
            MenuAction.SELECT_FURNITURE -> {
                val list = listOf(ObjectCategory.SOFA, ObjectCategory.TABLE, ObjectCategory.SIDE_TABLE, ObjectCategory.CHAIR, ObjectCategory.BOOKSHELF)
                activeSpawnCategory = list[(list.indexOf(activeSpawnCategory) + 1) % list.size]
            }
            MenuAction.SELECT_ITEMS -> {
                val list = listOf(ObjectCategory.SWORD, ObjectCategory.LAMP, ObjectCategory.BALL)
                activeSpawnCategory = list[(list.indexOf(activeSpawnCategory) + 1) % list.size]
            }
            MenuAction.SELECT_OBJECTS -> {
                val list = listOf(ObjectCategory.CRATE, ObjectCategory.BARREL)
                activeSpawnCategory = list[(list.indexOf(activeSpawnCategory) + 1) % list.size]
            }
            MenuAction.CLEAR_ALL -> spawnInitialRoom()
        }
    }

    private fun distance(a: FloatArray, b: FloatArray): Float {
        return sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]))
    }
}
