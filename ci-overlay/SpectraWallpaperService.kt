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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import kotlin.math.max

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
        private var temperature = "--°C"
        private var condition = "ЗАГРУЗКА ПОГОДЫ"
        private var weatherCode = -1
        private var lastUpdate = 0L
        private var loading = false
        private var frame = 0L
        private data class Particle(var x: Float, var y: Float, val speed: Float, val size: Float)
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
                    val temp = current.getDouble("temperature_2m").toInt()
                    val code = current.getInt("weather_code")
                    handler.post {
                        temperature = "$temp°C"
                        condition = describe(code)
                        weatherCode = code
                        loading = false
                        lastUpdate = System.currentTimeMillis()
                        if (visible) drawFrame()
                    }
                } catch (_: Exception) {
                    handler.post {
                        loading = false
                        if (condition == "ЗАГРУЗКА ПОГОДЫ") condition = "НЕТ СВЯЗИ С ПОГОДОЙ"
                        if (visible) drawFrame()
                    }
                } finally {
                    connection?.disconnect()
                }
            }.start()
        }

        private fun describe(code: Int) = when (code) {
            0 -> "ЯСНО"
            1, 2 -> "НЕБОЛЬШАЯ ОБЛАЧНОСТЬ"
            3 -> "ПАСМУРНО"
            45, 48 -> "ТУМАН"
            in 51..57 -> "МОРОСЬ"
            in 61..67, in 80..82 -> "ДОЖДЬ"
            in 71..77, 85, 86 -> "СНЕГ"
            in 95..99 -> "ГРОЗА"
            else -> "ПОГОДА В ПЕТРОЗАВОДСКЕ"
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
                    drawWeatherPanel(canvas)
                    drawPlate(canvas)
                    drawEffects(canvas)
                }
            } catch (_: Exception) {
            } finally {
                if (canvas != null) surfaceHolder.unlockCanvasAndPost(canvas)
            }
        }

        private fun drawWeatherPanel(c: Canvas) {
            val w = c.width.toFloat()
            val pad = w * .055f
            val box = RectF(pad, pad * 1.35f, w * .72f, pad * 9.5f)
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(165, 5, 12, 22)
            c.drawRoundRect(box, 22f, 22f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            paint.color = Color.argb(220, 70, 185, 255)
            c.drawRoundRect(box, 22f, 22f, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            paint.textSize = w * .038f
            c.drawText("ПЕТРОЗАВОДСК", box.left + 22f, box.top + 39f, paint)
            paint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            paint.textSize = w * .092f
            c.drawText(temperature, box.left + 20f, box.top + 112f, paint)
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = w * .026f
            paint.color = Color.rgb(130, 205, 255)
            c.drawText(condition, box.left + 22f, box.top + 151f, paint)
            paint.color = Color.WHITE
            paint.textSize = w * .043f
            c.drawText(SimpleDateFormat("HH:mm", Locale("ru")).format(Date()), box.left + 22f, box.bottom - 12f, paint)
        }

        private fun drawPlate(c: Canvas) {
            val w = c.width.toFloat()
            val plate = RectF(w * .365f, c.height * .652f, w * .635f, c.height * .681f)
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(242, 244, 239)
            c.drawRoundRect(plate, 4f, 4f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = Color.DKGRAY
            c.drawRoundRect(plate, 4f, 4f, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.BLACK
            paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = w * .030f
            c.drawText("Е366ХВ", plate.centerX() - w * .012f, plate.centerY() + w * .009f, paint)
            paint.textSize = w * .014f
            c.drawText("10 RUS", plate.right - w * .026f, plate.bottom - w * .004f, paint)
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
