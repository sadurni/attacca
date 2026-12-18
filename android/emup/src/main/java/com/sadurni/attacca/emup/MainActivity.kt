package com.sadurni.attacca.emup

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Attacca'em'up on the phone: the whole screen, sideways, a game of the song Attacca plays (on this
 * phone), in Attacca World itself ([Hunt]) or in the street ([Game]). A tap shoots where it falls;
 * shaking the phone reloads.
 */
class MainActivity : Activity() {
    private lateinit var view: GLSurfaceView
    private lateinit var link: Link
    private lateinit var game: Game
    private lateinit var hunt: Hunt
    private val worldView = WorldView()

    /** Playing in Attacca World (the first way), or in the street; kept. */
    @Volatile private var inWorld = true
    private var size = intArrayOf(1, 1)
    private var shookAt = 0L
    private val shake = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val g = Math.sqrt((e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble()) / SensorManager.GRAVITY_EARTH
            val now = System.currentTimeMillis()
            // (A good shake: well over the earth's pull, once in half a second.)
            if (g > 2.4 && now - shookAt > 500) { shookAt = now; if (inWorld) hunt.shaken() else game.shaken() }
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Up to the screen's edges, round the camera's cut-out too.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        link = Link(applicationContext)
        game = Game(this, link)
        game.onHurt { buzz() }
        link.world = worldView
        hunt = Hunt(this, link, worldView)
        hunt.onHurt { buzz() }
        // (A test on a debug build: "autoplay" in the intent, the game playing itself.)
        game.autoplay = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 && intent.getBooleanExtra("autoplay", false)
        val prefs = getSharedPreferences("emup", MODE_PRIVATE)
        inWorld = prefs.getBoolean("world", true)
        // (The test that plays itself: in the street.)
        if (game.autoplay) inWorld = false
        if (inWorld) hunt.started()
        game.onWorld = { inWorld = true; prefs.edit().putBoolean("world", true).apply(); hunt.started() }
        hunt.onStreet = { inWorld = false; prefs.edit().putBoolean("world", false).apply() }
        Sound.init()
        view = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            preserveEGLContextOnPause = true
            setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                    Tex.forget()
                    G.init()
                    game.glReady()
                    worldView.glReady()
                }

                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
                    size = intArrayOf(width, height)
                    G.size(width, height)
                }

                override fun onDrawFrame(gl: GL10?) = if (inWorld) hunt.frame(size[0], size[1]) else game.frame()
            })
        }
        setContentView(view)
        hideBars()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        val (w, h) = size[0] to size[1]
        val x = e.getX(i) * G.W / w; val y = e.getY(i) * G.H / h
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (inWorld) hunt.tap(x, y, 1) else game.tap(x, y, 1)
            // A second finger on the screen: reloading.
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) { if (inWorld) hunt.tap(x, y, 2) else game.tap(x, y, 2) }
        }
        return true
    }

    private fun buzz() {
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        runCatching { v?.vibrate(VibrationEffect.createOneShot(160, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    override fun onStart() {
        super.onStart()
        link.start()
    }

    override fun onResume() {
        super.onResume()
        view.onResume()
        Sound.start()
        (getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.let { sm ->
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(shake, it, SensorManager.SENSOR_DELAY_GAME) }
        }
    }

    override fun onPause() {
        (getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(shake)
        Sound.stop()
        view.onPause()
        super.onPause()
    }

    override fun onStop() {
        link.stop()
        super.onStop()
    }
}
