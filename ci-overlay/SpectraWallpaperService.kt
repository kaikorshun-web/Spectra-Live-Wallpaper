package com.sanek.spectralive

import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Random
import kotlin.math.max

private data class Particle(var x: Float, var y: Float, val speed: Float, val size: Float)

class SpectraWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = SpectraEngine()

    inner class SpectraEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val random = Random()
        private var lightsOn = true
        private var visible = false
        private var offBitmap: Bitmap? = null
        private var onBitmap: Bitmap? = null
        private var weatherCode = -1
        private var lastUpdate = 0L
        private var loading = false
        private var frame = 0L
        private val rain = ArrayList<Particle>()
        private val snow = ArrayList<Particle>()
        private val fog = ArrayList<Particle>()

        private val animator = object : Runnable {
            override fun run() {
                if (!visible) return
                frame++
                if (System.currentTimeMillis() - lastUpdate >= 30 * 60 * 1000L) fetchWeather()
                drawFrame()
                handler.postDelayed(this, 80L)
            }
        }

        init {
            setTouchEventsEnabled(true)
            offBitmap = BitmapFactory.decodeResource(resources, R.drawable.spectra_off)
            onBitmap = BitmapFactory.decodeResource(resources, R.drawable.spectra_on)
            repeat(90) { rain.add(Particle(random.nextFloat(), random.nextFloat(), .012f + random.nextFloat() * .014f, 2f)) }
            repeat(75) { snow.add(Particle(random.nextFloat(), random.nextFloat(), .0015f + random.nextFloat() * .004f, 2f + random.nextFloat() * 3f)) }
            repeat(12) { fog.add(Particle(random.nextFloat(), random.nextFloat(), .0005f, .12f + random.nextFloat() * .18f)) }
            fetchWeather()
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(animator)
            if (isVisible) {
                drawFrame()
                handler.post(animator)
                if (System.currentTimeMillis() - lastUpdate >= 30 * 60 * 1000L) fetchWeather()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            drawFrame()
        }

        override fun onTouchEvent(event: MotionEvent) {
            if (event.action == MotionEvent.ACTION_UP) {
                lightsOn = !lightsOn
                drawFrame()
            }
            super.onTouchEvent(event)
        }

        private fun fetchWeather() {
            if (loading) return
            loading = true
            lastUpdate = System.currentTimeMillis()
            Thread {
                var connection: HttpURLConnection? = null
                try {
                    val endpoint = "https://api.open-meteo.com/v1/forecast?latitude=61.7849&longitude=34.3469&current=temperature_2m,weather_code&timezone=Europe%2FMoscow"
                    connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10000
                        readTimeout = 10000
                        requestMethod = "GET"
                    }
                    val current = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getJSONObject("current")
                    val code = current.getInt("weather_code")
                    handler.post {
                        weatherCode = code
                        loading = false
                        lastUpdate = System.currentTimeMillis()
                        if (visible) drawFrame()
                    }
                } catch (_: Exception) {
                    handler.post {
                        loading = false
                        if (visible) drawFrame()
                    }
                } finally {
                    connection?.disconnect()
                }
            }.start()
        }

        private fun drawFrame() {
            if (!visible) return
            var canvas: Canvas? = null
            try {
                canvas = surfaceHolder.lockCanvas()
                if (canvas != null) {
                    val bitmap = if (lightsOn) onBitmap else offBitmap
                    if (bitmap != null) {
                        val scale = max(canvas.width.toFloat() / bitmap.width, canvas.height.toFloat() / bitmap.height)
                        val w = bitmap.width * scale
                        val h = bitmap.height * scale
                        canvas.drawBitmap(bitmap, null, RectF((canvas.width - w) / 2f, (canvas.height - h) / 2f, (canvas.width + w) / 2f, (canvas.height + h) / 2f), imagePaint)
                    }
                    drawEffects(canvas)
                }
            } catch (_: Exception) {
            } finally {
                if (canvas != null) surfaceHolder.unlockCanvasAndPost(canvas)
            }
        }

        private fun drawPlate(c: Canvas) {
            val w = c.width.toFloat()
            val h = c.height.toFloat()
            // Standard Russian plate proportions, with a separate regional field.
            val plate = RectF(w * .345f, h * .6515f, w * .655f, h * .6895f)
            val ph = plate.height()
            val pw = plate.width()

            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(250, 250, 246)
            c.drawRoundRect(plate, ph * .025f, ph * .025f, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(1.5f, ph * .018f)
            paint.color = Color.rgb(25, 25, 25)
            c.drawRoundRect(plate, ph * .025f, ph * .025f, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.BLACK
            paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            paint.textAlign = Paint.Align.CENTER

            // Six main characters stay strictly inside the large left section.
            val mainCenterX = plate.left + pw * .365f
            val mainMaxWidth = pw * .69f
            val mainText = "Е366ХВ"
            paint.textSize = ph * .62f
            val measured = paint.measureText(mainText)
            if (measured > mainMaxWidth) paint.textSize *= mainMaxWidth / measured
            c.drawText(mainText, mainCenterX, plate.top + ph * .735f, paint)

            // Narrow right-hand regional field: code above, RUS and flag below.
            val dividerX = plate.left + pw * .755f
            paint.color = Color.rgb(45, 45, 45)
            paint.strokeWidth = max(1f, ph * .014f)
            c.drawLine(dividerX, plate.top + ph * .08f, dividerX, plate.bottom - ph * .08f, paint)

            val regionCenterX = plate.left + pw * .865f
            paint.color = Color.BLACK
            paint.textSize = ph * .30f
            c.drawText("10", regionCenterX, plate.top + ph * .39f, paint)

            val rusCenterX = plate.left + pw * .835f
            paint.textSize = ph * .19f
            c.drawText("RUS", rusCenterX, plate.top + ph * .84f, paint)

            val flag = RectF(
                plate.left + pw * .895f,
                plate.top + ph * .68f,
                plate.left + pw * .965f,
                plate.top + ph * .80f
            )
            paint.color = Color.WHITE
            c.drawRect(flag.left, flag.top, flag.right, flag.top + flag.height() / 3f, paint)
            paint.color = Color.rgb(0, 57, 166)
            c.drawRect(flag.left, flag.top + flag.height() / 3f, flag.right, flag.top + flag.height() * 2f / 3f, paint)
            paint.color = Color.rgb(213, 43, 30)
            c.drawRect(flag.left, flag.top + flag.height() * 2f / 3f, flag.right, flag.bottom, paint)

            paint.textAlign = Paint.Align.LEFT
        }

        private fun drawEffects(c: Canvas) {
            val w = c.width.toFloat()
            val h = c.height.toFloat()
            val groundY = h * .79f

            // Rain: several visual depths, varied streak length and speed.
            when (weatherCode) {
                in 51..67, in 80..82, in 95..99 -> {
                    rain.forEachIndexed { index, p ->
                        p.y += p.speed * (if (index % 3 == 0) 1.7f else 1f)
                        p.x -= p.speed * .20f
                        if (p.y > 1.04f || p.x < -.05f) {
                            p.y = -.04f
                            p.x = random.nextFloat() * 1.08f
                        }
                        val depth = (index % 4) / 3f
                        val alpha = (65 + depth * 125).toInt()
                        paint.color = Color.argb(alpha, 145, 195, 235)
                        paint.strokeWidth = .7f + depth * 2.2f
                        paint.strokeCap = Paint.Cap.ROUND
                        val length = h * (.010f + depth * .027f)
                        c.drawLine(p.x * w, p.y * h, p.x * w - length * .22f, p.y * h + length, paint)
                    }

                    // Fine spray and small impacts over the wet road.
                    paint.color = Color.argb(75, 155, 195, 225)
                    paint.strokeWidth = 1.2f
                    repeat(24) { i ->
                        val phase = (frame * .018f + i * .417f) % 1f
                        val x = ((i * .173f) % 1f) * w
                        val y = groundY + phase * h * .16f
                        val radius = 1.2f + phase * 3.5f
                        paint.style = Paint.Style.STROKE
                        c.drawCircle(x, y, radius, paint)
                    }
                    paint.style = Paint.Style.FILL

                    // A subtle cool haze makes the rain sit inside the scene.
                    paint.shader = LinearGradient(0f, h * .48f, 0f, h * .94f,
                        intArrayOf(Color.TRANSPARENT, Color.argb(28, 80, 125, 175), Color.TRANSPARENT),
                        floatArrayOf(0f, .62f, 1f), Shader.TileMode.CLAMP)
                    c.drawRect(0f, h * .48f, w, h * .94f, paint)
                    paint.shader = null
                }
                in 71..77, 85, 86 -> {
                    // Snow: varied sizes, drift and a little foreground depth.
                    snow.forEachIndexed { index, p ->
                        val depth = (index % 5) / 4f
                        p.y += p.speed * (1f + depth * 1.8f)
                        p.x += kotlin.math.sin(frame * (.012 + depth * .012) + p.y * 9).toFloat() * (.00035f + depth * .0008f)
                        if (p.y > 1.04f) { p.y = -.03f; p.x = random.nextFloat() }
                        val radius = p.size * (.65f + depth * 1.2f)
                        paint.color = Color.argb((110 + depth * 130).toInt(), 245, 249, 255)
                        c.drawCircle(p.x * w, p.y * h, radius, paint)
                        if (depth > .65f) {
                            paint.color = Color.argb(55, 220, 235, 255)
                            c.drawCircle(p.x * w - radius * .35f, p.y * h - radius * .35f, radius * 1.8f, paint)
                        }
                    }
                }
                45, 48 -> {
                    // Fog bands with soft edges, drifting independently.
                    fog.forEachIndexed { index, p ->
                        p.x += .00022f + (index % 3) * .00012f
                        if (p.x > 1.35f) p.x = -.35f
                        val y = h * (.34f + p.y * .42f)
                        val band = RectF(p.x * w - w * .34f, y, p.x * w + w * .34f, y + h * .075f)
                        paint.shader = LinearGradient(band.left, y, band.right, y,
                            intArrayOf(Color.TRANSPARENT, Color.argb(34, 190, 205, 220), Color.argb(48, 205, 215, 228), Color.TRANSPARENT),
                            floatArrayOf(0f, .35f, .65f, 1f), Shader.TileMode.CLAMP)
                        c.drawRect(band, paint)
                        paint.shader = null
                    }
                }
                in 1..3 -> {
                    // Thin high cloud veil; clear weather (code 0) stays untouched.
                    paint.shader = LinearGradient(0f, h * .12f, 0f, h * .68f,
                        intArrayOf(Color.argb(0, 175, 195, 220), Color.argb(if (weatherCode == 3) 38 else 17, 165, 185, 210), Color.TRANSPARENT),
                        floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP)
                    c.drawRect(0f, h * .12f, w, h * .68f, paint)
                    paint.shader = null
                }
            }

            // Thunderstorm: brief double flash, not a constant white overlay.
            if (weatherCode in 95..99) {
                val phase = frame % 1700L
                val flash = when (phase) {
                    in 0L..1L -> 78
                    in 3L..4L -> 38
                    in 7L..8L -> 105
                    else -> 0
                }
                if (flash > 0) {
                    paint.color = Color.argb(flash, 190, 215, 255)
                    c.drawRect(0f, 0f, w, h, paint)
                }
            }
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(animator)
            offBitmap?.recycle()
            onBitmap?.recycle()
            offBitmap = null
            onBitmap = null
            super.onDestroy()
        }
    }
}
