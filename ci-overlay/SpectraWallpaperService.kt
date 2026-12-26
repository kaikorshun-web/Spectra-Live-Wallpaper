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
        private var lampColor = Color.rgb(40, 130, 255)
        private var tintedLeft: Bitmap? = null
        private var tintedRight: Bitmap? = null
        private var tintedColor: Int = Color.TRANSPARENT
        private var touchDownAt = 0L
        private var touchDownX = 0f
        private var touchDownY = 0f
        private val lampColors = intArrayOf(
            Color.rgb(35, 125, 255), Color.rgb(255, 48, 55),
            Color.rgb(40, 235, 105), Color.rgb(170, 65, 255),
            Color.rgb(20, 220, 215), Color.rgb(255, 210, 35),
            Color.rgb(255, 70, 190), Color.rgb(255, 255, 255)
        )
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
            val w = surfaceHolder.surfaceFrame.width().toFloat().coerceAtLeast(1f)
            val h = surfaceHolder.surfaceFrame.height().toFloat().coerceAtLeast(1f)
            fun isLamp(x: Float, y: Float): Boolean {
                val left = x in (w * .075f)..(w * .235f) && y in (h * .505f)..(h * .615f)
                val right = x in (w * .765f)..(w * .925f) && y in (h * .505f)..(h * .615f)
                return left || right
            }
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownAt = System.currentTimeMillis()
                    touchDownX = event.x
                    touchDownY = event.y
                }
                MotionEvent.ACTION_UP -> {
                    if (isLamp(touchDownX, touchDownY) && isLamp(event.x, event.y)) {
                        if (System.currentTimeMillis() - touchDownAt >= 550L) {
                            lightsOn = false
                        } else {
                            lightsOn = true
                            val next = lampColors[random.nextInt(lampColors.size)]
                            lampColor = if (lampColors.size > 1 && next == lampColor)
                                lampColors[(lampColors.indexOf(next) + 1) % lampColors.size] else next
                            tintedLeft?.recycle()
                            tintedRight?.recycle()
                            tintedLeft = null
                            tintedRight = null
                            tintedColor = Color.TRANSPARENT
                        }
                        drawFrame()
                    }
                }
                MotionEvent.ACTION_CANCEL -> touchDownAt = 0L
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
                    val sourceBitmap = if (lightsOn) onBitmap else offBitmap
                    val bitmap = sourceBitmap
                    if (bitmap != null) {
                        val scale = max(canvas.width.toFloat() / bitmap.width, canvas.height.toFloat() / bitmap.height)
                        val w = bitmap.width * scale
                        val h = bitmap.height * scale
                        canvas.drawBitmap(bitmap, null, RectF((canvas.width - w) / 2f, (canvas.height - h) / 2f, (canvas.width + w) / 2f, (canvas.height + h) / 2f), imagePaint)
                        if (lightsOn) drawTintedHeadlights(canvas, bitmap, RectF((canvas.width - w) / 2f, (canvas.height - h) / 2f, (canvas.width + w) / 2f, (canvas.height + h) / 2f))
                    }
                    drawEffects(canvas)
                }
            } catch (_: Exception) {
            } finally {
                if (canvas != null) surfaceHolder.unlockCanvasAndPost(canvas)
            }
        }

        private fun drawTintedHeadlights(c: Canvas, source: Bitmap, dst: RectF) {
            if (tintedColor != lampColor || tintedLeft == null || tintedRight == null) {
                tintedLeft?.recycle()
                tintedRight?.recycle()
                val target = FloatArray(3)
                Color.colorToHSV(lampColor, target)
                fun makePatch(x1: Float, y1: Float, x2: Float, y2: Float, polygon: Array<PointF>): Bitmap {
                    val x = (source.width * x1).toInt().coerceIn(0, source.width - 1)
                    val y = (source.height * y1).toInt().coerceIn(0, source.height - 1)
                    val right = (source.width * x2).toInt().coerceIn(x + 1, source.width)
                    val bottom = (source.height * y2).toInt().coerceIn(y + 1, source.height)
                    val patch = Bitmap.createBitmap(source, x, y, right - x, bottom - y).copy(Bitmap.Config.ARGB_8888, true)
                    val pixels = IntArray(patch.width * patch.height)
                    patch.getPixels(pixels, 0, patch.width, 0, 0, patch.width, patch.height)
                    val hsv = FloatArray(3)
                    fun inside(px: Float, py: Float): Boolean {
                        var hit = false
                        var j = polygon.size - 1
                        for (i in polygon.indices) {
                            val xi = polygon[i].x * source.width - x
                            val yi = polygon[i].y * source.height - y
                            val xj = polygon[j].x * source.width - x
                            val yj = polygon[j].y * source.height - y
                            if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi + 0.00001f) + xi) hit = !hit
                            j = i
                        }
                        return hit
                    }
                    for (py in 0 until patch.height) {
                        for (px in 0 until patch.width) {
                            val i = py * patch.width + px
                            val color = pixels[i]
                            if (!inside(px.toFloat(), py.toFloat())) {
                                pixels[i] = Color.TRANSPARENT
                                continue
                            }
                            Color.colorToHSV(color, hsv)
                            // Only the luminous blue LED strips inside the hand-drawn lamp contour.
                            if (hsv[1] > .48f && hsv[2] > .42f && hsv[0] in 185f..250f) {
                                hsv[0] = target[0]
                                hsv[1] = max(hsv[1], .86f).coerceAtMost(1f)
                                pixels[i] = Color.HSVToColor(Color.alpha(color), hsv)
                            } else {
                                pixels[i] = Color.TRANSPARENT
                            }
                        }
                    }
                    patch.setPixels(pixels, 0, patch.width, 0, 0, patch.width, patch.height)
                    return patch
                }
                val leftContour = arrayOf(
                    PointF(.116f,.537f), PointF(.137f,.536f), PointF(.151f,.554f),
                    PointF(.185f,.562f), PointF(.205f,.562f), PointF(.214f,.553f),
                    PointF(.225f,.539f), PointF(.239f,.539f), PointF(.252f,.557f),
                    PointF(.291f,.562f), PointF(.305f,.558f), PointF(.310f,.566f),
                    PointF(.285f,.570f), PointF(.205f,.569f), PointF(.145f,.565f)
                )
                val rightContour = arrayOf(
                    PointF(.690f,.558f), PointF(.705f,.562f), PointF(.748f,.557f),
                    PointF(.761f,.539f), PointF(.775f,.539f), PointF(.786f,.553f),
                    PointF(.795f,.562f), PointF(.815f,.562f), PointF(.849f,.554f),
                    PointF(.863f,.536f), PointF(.884f,.537f), PointF(.855f,.565f),
                    PointF(.795f,.569f), PointF(.715f,.570f)
                )
                tintedLeft = makePatch(.075f,.526f,.315f,.575f,leftContour)
                tintedRight = makePatch(.685f,.526f,.925f,.575f,rightContour)
                tintedColor = lampColor
            }
            val sx = dst.width() / source.width
            val sy = dst.height() / source.height
            val leftRect = RectF(dst.left + source.width * .075f * sx, dst.top + source.height * .526f * sy,
                dst.left + source.width * .315f * sx, dst.top + source.height * .575f * sy)
            val rightRect = RectF(dst.left + source.width * .685f * sx, dst.top + source.height * .526f * sy,
                dst.left + source.width * .925f * sx, dst.top + source.height * .575f * sy)
            tintedLeft?.let { c.drawBitmap(it, null, leftRect, imagePaint) }
            tintedRight?.let { c.drawBitmap(it, null, rightRect, imagePaint) }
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
            val now = frame.toFloat()
            val storm = weatherCode in 95..99
            val raining = weatherCode in 51..67 || weatherCode in 80..82 || storm
            val snowing = weatherCode in 71..77 || weatherCode == 85 || weatherCode == 86
            val foggy = weatherCode == 45 || weatherCode == 48

            // Actual LED pixels are recolored in the source bitmap, not covered with dots.

            if (raining) {
                // Three depth planes. The foreground drops are wider, softer and faster.
                for (i in rain.indices) {
                    val p = rain[i]
                    val depth = (i % 9) / 8f
                    val speed = p.speed * (1.0f + depth * 2.8f)
                    p.y += speed
                    p.x -= speed * (.12f + depth * .20f)
                    if (p.y > 1.03f || p.x < -.06f) {
                        p.y = -.03f - random.nextFloat() * .15f
                        p.x = random.nextFloat() * 1.08f
                    }
                    val px = p.x * w
                    val py = p.y * h
                    val length = h * (.004f + depth * .020f)
                    paint.color = Color.argb((42 + depth * 125).toInt(), 185, 211, 235)
                    paint.strokeWidth = .45f + depth * 1.35f
                    paint.strokeCap = Paint.Cap.ROUND
                    if (depth > .62f) {
                        paint.alpha = (35 + depth * 75).toInt()
                        c.drawLine(px - 1.5f, py, px - length * .12f, py + length, paint)
                    } else {
                        c.drawLine(px, py, px - length * .10f, py + length, paint)
                    }
                }

                // Wet asphalt: layered, broken highlights rather than uniform vertical bars.
                // These are screen-space effects; the road area is an approximate composition mask.
                val roadTop = h * .685f
                val roadBottom = h * .985f
                val shimmer = .68f + .22f * kotlin.math.sin(now * .037f)
                for (side in 0..1) {
                    val lampX = w * if (side == 0) .145f else .855f
                    val spread = w * .095f
                    // Broad, soft light pool fading into the road.
                    paint.shader = LinearGradient(0f, roadTop, 0f, roadBottom,
                        intArrayOf(Color.argb(0, 30, 115, 255),
                            Color.argb(78, Color.red(lampColor), Color.green(lampColor), Color.blue(lampColor)),
                            Color.argb(36, Color.red(lampColor), Color.green(lampColor), Color.blue(lampColor)),
                            Color.TRANSPARENT),
                        floatArrayOf(0f, .18f, .62f, 1f), Shader.TileMode.CLAMP)
                    c.drawOval(RectF(lampX - spread, roadTop, lampX + spread, roadBottom), paint)
                    paint.shader = null

                    // Irregular, broken reflections with perspective compression.
                    for (j in 0..24) {
                        val phase = (now * (.006f + (j % 5) * .0011f) + j * .113f + side * .29f) % 1f
                        val y = roadTop + phase * (roadBottom - roadTop)
                        val taper = 1f - phase * .76f
                        val drift = kotlin.math.sin(now * .013f + j * 1.91f).toFloat()
                        val x = lampX + drift * spread * .43f
                        val halfWidth = (w * (.008f + (j % 4) * .003f)) * taper
                        val height = h * (.0012f + phase * .0032f)
                        val alpha = ((42f + shimmer * 58f) * taper).toInt()
                        paint.shader = LinearGradient(x - halfWidth, y, x + halfWidth, y,
                            intArrayOf(Color.TRANSPARENT,
                                Color.argb(alpha, Color.red(lampColor), Color.green(lampColor), Color.blue(lampColor)),
                                Color.argb((alpha * .72f).toInt(), (Color.red(lampColor) * .72f + 255 * .28f).toInt(), (Color.green(lampColor) * .72f + 255 * .28f).toInt(), (Color.blue(lampColor) * .72f + 255 * .28f).toInt()),
                                Color.TRANSPARENT),
                            floatArrayOf(0f, .36f, .57f, 1f), Shader.TileMode.CLAMP)
                        c.drawRoundRect(RectF(x - halfWidth, y, x + halfWidth, y + height),
                            height, height, paint)
                        paint.shader = null
                    }

                    // Small sharp glints, fixed in place but breathing with the light.
                    for (j in 0..34) {
                        val phase = (j * .173f + side * .37f) % 1f
                        val x = lampX + (randomValue(j * 31 + side * 97) - .5f) * spread * 2f
                        val y = roadTop + phase * (roadBottom - roadTop)
                        val twinkle = .35f + .65f * kotlin.math.abs(kotlin.math.sin(now * .021f + j * 2.3f))
                        paint.color = Color.argb((8f + twinkle * 32f).toInt(), Color.red(lampColor), Color.green(lampColor), Color.blue(lampColor))
                        c.drawOval(RectF(x, y, x + .8f + phase * 1.8f, y + .5f + phase),
                            paint)
                    }
                }

                // Raindrop impacts on the road: expanding elliptical ripples and short upward splashes.
                for (i in 0..17) {
                    val cycle = 42f + (i % 6) * 11f
                    val phase = ((now + i * 19f) % cycle) / cycle
                    val x = w * (.12f + randomValue(i * 47 + 9) * .76f)
                    val y = roadTop + h * (.035f + randomValue(i * 71 + 4) * .24f)
                    val radius = (2f + phase * 13f) * (h / 1000f).coerceAtLeast(.45f)
                    val alpha = ((1f - phase) * 62f).toInt()
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1f + (1f - phase) * 1.2f
                    paint.color = Color.argb(alpha, 170, 205, 240)
                    c.drawOval(RectF(x - radius * 1.8f, y - radius * .34f,
                        x + radius * 1.8f, y + radius * .34f), paint)
                    paint.style = Paint.Style.FILL
                    if (phase < .28f) {
                        val splashAlpha = ((.28f - phase) * 150f).toInt()
                        paint.color = Color.argb(splashAlpha, 190, 218, 245)
                        c.drawLine(x, y, x - radius * .55f, y - radius * 1.5f, paint)
                        c.drawLine(x, y, x + radius * .42f, y - radius * 1.15f, paint)
                    }
                }
                paint.style = Paint.Style.FILL
                // A thin atmospheric veil sits only in the distance, not over the whole car.
                paint.shader = LinearGradient(0f, h * .47f, 0f, h * .79f,
                    intArrayOf(Color.TRANSPARENT, Color.argb(19, 115, 145, 185), Color.TRANSPARENT),
                    floatArrayOf(0f, .58f, 1f), Shader.TileMode.CLAMP)
                c.drawRect(0f, h * .47f, w, h * .79f, paint)
                paint.shader = null
            }

            if (snowing) {
                snow.forEachIndexed { index, p ->
                    val depth = (index % 6) / 5f
                    p.y += p.speed * (1f + depth * 2.1f)
                    p.x += kotlin.math.sin(now * (.009f + depth * .013f) + p.y * 8f).toFloat() * (.00025f + depth * .00075f)
                    if (p.y > 1.04f) { p.y = -.04f; p.x = random.nextFloat() }
                    val radius = p.size * (.55f + depth * 1.55f)
                    paint.color = Color.argb((90 + depth * 145).toInt(), 239, 246, 255)
                    c.drawCircle(p.x * w, p.y * h, radius, paint)
                    if (depth > .72f) {
                        paint.color = Color.argb(34, 225, 239, 255)
                        c.drawCircle(p.x * w, p.y * h, radius * 2.5f, paint)
                    }
                }
            }

            if (foggy || raining) {
                // Multiple soft, low-contrast fog sheets with different drift rates.
                fog.forEachIndexed { index, p ->
                    p.x += .00010f + (index % 4) * .000055f
                    if (p.x > 1.45f) p.x = -.45f
                    val y = h * (.39f + p.y * .40f)
                    val half = w * (.20f + (index % 3) * .055f)
                    val alpha = if (foggy) 27 else 10
                    paint.shader = LinearGradient(p.x * w - half, y, p.x * w + half, y,
                        intArrayOf(Color.TRANSPARENT,
                            Color.argb(alpha, 190, 205, 222),
                            Color.argb((alpha * .72f).toInt(), 205, 216, 230),
                            Color.TRANSPARENT),
                        floatArrayOf(0f, .38f, .64f, 1f), Shader.TileMode.CLAMP)
                    c.drawRect(p.x * w - half, y - h * .025f, p.x * w + half, y + h * .025f, paint)
                    paint.shader = null
                }
            }

            if (weatherCode in 1..3) {
                paint.shader = LinearGradient(0f, h * .12f, 0f, h * .66f,
                    intArrayOf(Color.TRANSPARENT,
                        Color.argb(if (weatherCode == 3) 30 else 13, 165, 185, 210),
                        Color.TRANSPARENT),
                    floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP)
                c.drawRect(0f, h * .12f, w, h * .66f, paint)
                paint.shader = null
            }

            if (storm) {
                val phase = frame % 190L
                val flash = when (phase) {
                    in 0L..1L -> 42
                    in 3L..4L -> 19
                    in 8L..9L -> 58
                    else -> 0
                }
                if (flash > 0) {
                    paint.color = Color.argb(flash, 190, 215, 255)
                    c.drawRect(0f, 0f, w, h * .78f, paint)
                }
            }
        }

        private fun randomValue(seed: Int): Float {
            val v = kotlin.math.sin(seed * 12.9898f + frame * .001f) * 43758.5453f
            return v - kotlin.math.floor(v)
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(animator)
            offBitmap?.recycle()
            onBitmap?.recycle()
            tintedLeft?.recycle()
            tintedRight?.recycle()
            tintedLeft = null
            tintedRight = null
            offBitmap = null
            onBitmap = null
            super.onDestroy()
        }
    }
}
