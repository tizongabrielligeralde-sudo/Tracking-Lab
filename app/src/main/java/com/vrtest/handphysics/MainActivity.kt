package com.vrtest.handphysics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.util.Size
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var glSurfaceView: GLSurfaceView
    private lateinit var menuPanel: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var renderer: VRRenderer
    private lateinit var sensorManager: SensorManager
    private lateinit var handTracker: HandTrackerHelper

    private var cameraProvider: ProcessCameraProvider? = null
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var isHighQualityCamera = false

    // Sensor fusion state
    private val rotationMatrix = FloatArray(16)
    private val accelValues = FloatArray(3)
    private var lastTimestamp = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        renderer = VRRenderer(this) { toggleCameraQuality() }

        glSurfaceView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }

        val root = FrameLayout(this)
        root.addView(
            glSurfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        menuPanel = buildMenuUi()
        root.addView(menuPanel)

        val menuToggleBtn = Button(this).apply {
            text = "2D Menu"
            setOnClickListener { toggleMenu() }
        }
        val toggleParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            setMargins(24, 24, 24, 24)
        }
        root.addView(menuToggleBtn, toggleParams)

        setContentView(root)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        handTracker = HandTrackerHelper(this) { handData ->
            renderer.updateHandTracking(handData)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 101)
        }
    }

    private fun refreshMenuStatus() {
        val held = renderer.physicsWorld.heldItemLabel
        val targets = renderer.physicsWorld.knockdownCount
        val dummies = renderer.physicsWorld.dummiesDefeated
        val speed = String.format("%.1f", renderer.physicsWorld.walkSpeed)
        statusText.text = "Held: $held | Dummies: $dummies | Targets: $targets | ${speed}m/s"
    }

    private fun buildMenuUi(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E6181B20"))
            setPadding(32, 28, 32, 28)
            visibility = View.VISIBLE
        }
        panel.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val title = TextView(this).apply {
            text = "2D VR Menu"
            setTextColor(Color.WHITE)
            textSize = 18f
        }
        panel.addView(title)

        statusText = TextView(this).apply {
            text = "Held: None | Dummies: 0 | Targets: 0 | 2.6m/s"
            setTextColor(Color.parseColor("#80F5FF"))
            textSize = 13f
            setPadding(0, 6, 0, 10)
        }
        panel.addView(statusText)

        val recenterBtn = Button(this).apply {
            text = "Recenter Camera"
            setOnClickListener {
                glSurfaceView.queueEvent {
                    renderer.recenterCamera()
                    runOnUiThread {
                        refreshMenuStatus()
                        Toast.makeText(this@MainActivity, "Camera Recentered", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        panel.addView(recenterBtn)

        val resetRoomBtn = Button(this).apply {
            text = "Reset Room"
            setOnClickListener {
                glSurfaceView.queueEvent {
                    renderer.physicsWorld.spawnInitialRoom()
                    runOnUiThread {
                        refreshMenuStatus()
                        Toast.makeText(this@MainActivity, "Room Reset", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        panel.addView(resetRoomBtn)

        val summonBtn = Button(this).apply {
            text = "Summon Sword / Hammer"
            setOnClickListener {
                glSurfaceView.queueEvent {
                    val pw = renderer.physicsWorld
                    val summoned = pw.summonWeaponToFront(floatArrayOf(pw.walkX, pw.floorY + 0.65f, pw.walkZ - 0.9f))
                    runOnUiThread {
                        refreshMenuStatus()
                        Toast.makeText(this@MainActivity, "Summoned: $summoned", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        panel.addView(summonBtn)

        val dropBtn = Button(this).apply {
            text = "Drop Held Item"
            setOnClickListener {
                glSurfaceView.queueEvent {
                    renderer.physicsWorld.releaseHeldItem()
                    runOnUiThread {
                        refreshMenuStatus()
                        Toast.makeText(this@MainActivity, "Released Held Item", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        panel.addView(dropBtn)

        val speedBtn = Button(this).apply {
            text = "Walk Speed: 2.6m/s"
            setOnClickListener {
                glSurfaceView.queueEvent {
                    val newSpeed = renderer.physicsWorld.cycleWalkSpeed()
                    runOnUiThread {
                        text = "Walk Speed: ${String.format("%.1f", newSpeed)}m/s"
                        refreshMenuStatus()
                    }
                }
            }
        }
        panel.addView(speedBtn)

        val gyroSwitch = Switch(this).apply {
            text = "Gyroscope"
            isChecked = true
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked -> renderer.useGyro = checked }
        }
        panel.addView(gyroSwitch)

        val accelSwitch = Switch(this).apply {
            text = "Accelerometer"
            isChecked = true
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked -> renderer.useAccelerometer = checked }
        }
        panel.addView(accelSwitch)

        val lensBtn = Button(this).apply {
            text = "Lens: Normal"
            setOnClickListener {
                renderer.lensMode = (renderer.lensMode + 1) % 3
                text = when (renderer.lensMode) {
                    1 -> "Lens: Wide"
                    2 -> "Lens: Zoom"
                    else -> "Lens: Normal"
                }
            }
        }
        panel.addView(lensBtn)

        val camQualityBtn = Button(this).apply {
            text = "Camera: Low (Fast)"
            setOnClickListener {
                toggleCameraQuality()
                text = if (isHighQualityCamera) "Camera: High (720p)" else "Camera: Low (Fast)"
            }
        }
        panel.addView(camQualityBtn)

        val playBtn = Button(this).apply {
            text = "Play"
            setOnClickListener {
                menuPanel.visibility = View.GONE
                glSurfaceView.queueEvent { renderer.recenterCamera() }
            }
        }
        panel.addView(playBtn)

        val closeBtn = Button(this).apply {
            text = "Close Menu"
            setOnClickListener { menuPanel.visibility = View.GONE }
        }
        panel.addView(closeBtn)

        return panel
    }

    private fun toggleMenu() {
        val show = menuPanel.visibility != View.VISIBLE
        menuPanel.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            glSurfaceView.queueEvent {
                runOnUiThread { refreshMenuStatus() }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            Toast.makeText(this, "Camera permission required for hand tracking", Toast.LENGTH_LONG).show()
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val isStick = event.isFromSource(InputDevice.SOURCE_JOYSTICK) ||
            event.isFromSource(InputDevice.SOURCE_GAMEPAD)
        if (isStick && event.action == MotionEvent.ACTION_MOVE) {
            val deadzone = 0.2f
            val rawX = event.getAxisValue(MotionEvent.AXIS_X)
            val rawY = event.getAxisValue(MotionEvent.AXIS_Y)
            val sx = if (abs(rawX) > deadzone) rawX else 0f
            val sy = if (abs(rawY) > deadzone) rawY else 0f
            renderer.setStickInput(sx, sy)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            toggleMenu()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_L1 || keyCode == KeyEvent.KEYCODE_BUTTON_R1) {
            glSurfaceView.queueEvent { renderer.physicsWorld.setControllerGrab(true) }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BUTTON_SELECT || keyCode == KeyEvent.KEYCODE_BUTTON_START) {
            glSurfaceView.queueEvent {
                val pw = renderer.physicsWorld
                val summoned = pw.summonWeaponToFront(floatArrayOf(pw.walkX, pw.floorY + 0.65f, pw.walkZ - 0.9f))
                runOnUiThread {
                    Toast.makeText(this, "Summoned: $summoned", Toast.LENGTH_SHORT).show()
                }
            }
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y -> {
                glSurfaceView.queueEvent {
                    val locked = renderer.triggerInstantSwordGrip()
                    runOnUiThread {
                        val msg = if (locked) "Sword Forever Grip: ON" else "Sword Forever Grip: OFF"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_L1 || keyCode == KeyEvent.KEYCODE_BUTTON_R1) {
            glSurfaceView.queueEvent { renderer.physicsWorld.setControllerGrab(false) }
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun toggleCameraQuality() {
        isHighQualityCamera = !isHighQualityCamera
        runOnUiThread {
            val mode = if (isHighQualityCamera) "HIGH (Detailed 1280x720)" else "LOW (Fast 320x240)"
            Toast.makeText(this, "Camera Quality: $mode", Toast.LENGTH_SHORT).show()
            startCamera()
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()
            cameraProvider?.unbindAll()

            val targetSize = if (isHighQualityCamera) Size(1280, 720) else Size(320, 240)
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                ).build()

            val imageAnalysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()

            imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                handTracker.processImage(imageProxy)
            }

            try {
                cameraProvider?.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, imageAnalysis)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView.onResume()
        sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        super.onPause()
        glSurfaceView.queueEvent { renderer.physicsWorld.releaseHeldItem() }
        glSurfaceView.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                val remapped = FloatArray(16)
                SensorManager.remapCoordinateSystem(
                    rotationMatrix,
                    SensorManager.AXIS_Y,
                    SensorManager.AXIS_MINUS_X,
                    remapped
                )
                renderer.updateHeadRotation(remapped)
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val now = event.timestamp
                if (lastTimestamp != 0L) {
                    val dt = (now - lastTimestamp) * 1e-9f
                    val ax = if (abs(event.values[0]) > 0.35f) event.values[0] else 0f
                    val ay = if (abs(event.values[1]) > 0.35f) event.values[1] else 0f
                    val az = if (abs(event.values[2]) > 0.35f) event.values[2] else 0f
                    accelValues[0] = ax
                    accelValues[1] = ay
                    accelValues[2] = az
                    renderer.updateHeadAcceleration(accelValues, dt)
                }
                lastTimestamp = now
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
