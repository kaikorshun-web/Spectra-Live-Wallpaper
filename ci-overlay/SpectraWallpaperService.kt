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
                    drawPlate(canvas)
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
            when (weatherCode) {
                in 51..67, in 80..82 -> {
                    paint.color = Color.argb(125, 100, 175, 230)
                    paint.strokeWidth = 2f
                    rain.forEach {
                        it.y += it.speed
                        if (it.y > 1.05f) { it.y = -.05f; it.x = random.nextFloat() }
                        c.drawLine(it.x * w, it.y * h, (it.x - .012f) * w, (it.y + .035f) * h, paint)
                    }
                }
                in 71..77, 85, 86 -> {
                    paint.color = Color.argb(220, 245, 250, 255)
                    snow.forEach {
                        it.y += it.speed
                        it.x += kotlin.math.sin(frame * .025 + it.y * 12).toFloat() * .0007f
                        if (it.y > 1.04f) { it.y = -.03f; it.x = random.nextFloat() }
                        c.drawCircle(it.x * w, it.y * h, it.size, paint)
                    }
                }
                45, 48 -> fog.forEach {
                    it.x += .0005f
                    if (it.x > 1.2f) it.x = -.2f
                    paint.color = Color.argb(25, 220, 230, 240)
                    c.drawOval(RectF(it.x * w - w * it.size, it.y * h, it.x * w + w * it.size, it.y * h + h * .055f), paint)
                }
                else -> if (weatherCode in 1..3) {
                    paint.color = Color.argb(22, 170, 205, 235)
                    c.drawCircle(w * .84f, h * .15f, w * .16f, paint)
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
