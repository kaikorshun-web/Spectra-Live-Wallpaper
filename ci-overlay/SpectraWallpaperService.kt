package com.sanek.spectralive

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.*
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.MotionEvent
import android.view.SurfaceHolder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Random
import java.util.Locale
import kotlin.math.max

private data class Particle(var x: Float, var y: Float, val speed: Float, val size: Float)

class SpectraWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = SpectraEngine()

    inner class SpectraEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val random = Random()
        private val locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        private var currentLatitude: Double? = null
        private var currentLongitude: Double? = null
        private var locationUpdatesStarted = false
        private val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val oldLat = currentLatitude
                val oldLon = currentLongitude
                currentLatitude = location.latitude
                currentLongitude = location.longitude
                if (oldLat == null || oldLon == null) {
                    fetchWeather()
                } else {
                    val distance = FloatArray(1)
                    Location.distanceBetween(oldLat, oldLon, location.latitude, location.longitude, distance)
                    if (distance[0] >= 500f || System.currentTimeMillis() - lastUpdate >= 30 * 60 * 1000L) {
                        fetchWeather()
                    }
                }
            }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated by Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        private var lightsOn = true
        private var lampColor = Color.rgb(40, 130, 255)
        private var headlightsNeedRecolor = true
        private var originalLeftPixels: IntArray? = null
        private var originalRightPixels: IntArray? = null
        private var lampPatchWidth = 0
        private var lampPatchHeight = 0
        private var touchDownAt = 0L
        private var touchDownX = 0f
        private var touchDownY = 0f
        private val lampColors = intArrayOf(
            Color.rgb(40, 130, 255),  // standard blue
            Color.rgb(255, 35, 35),   // red
            Color.rgb(255, 205, 20),  // yellow
            Color.rgb(35, 235, 75)    // green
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
                if (currentLatitude != null && System.currentTimeMillis() - lastUpdate >= 30 * 60 * 1000L) fetchWeather()
                drawFrame()
                handler.postDelayed(this, 80L)
            }
        }

        init {
            setTouchEventsEnabled(true)
            offBitmap = BitmapFactory.decodeResource(resources, R.drawable.spectra_off)
            val mutableOptions = BitmapFactory.Options().apply {
                inMutable = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            onBitmap = BitmapFactory.decodeResource(resources, R.drawable.spectra_on, mutableOptions)
            captureOriginalHeadlightPixels()
            repeat(90) { rain.add(Particle(random.nextFloat(), random.nextFloat(), .012f + random.nextFloat() * .014f, 2f)) }
            repeat(75) { snow.add(Particle(random.nextFloat(), random.nextFloat(), .0015f + random.nextFloat() * .004f, 2f + random.nextFloat() * 3f)) }
            repeat(12) { fog.add(Particle(random.nextFloat(), random.nextFloat(), .0005f, .12f + random.nextFloat() * .18f)) }
            startLocationUpdates()
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(animator)
            if (isVisible) {
                drawFrame()
                handler.post(animator)
                startLocationUpdates()
                if (currentLatitude != null && System.currentTimeMillis() - lastUpdate >= 30 * 60 * 1000L) fetchWeather()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            drawFrame()
        }

        override fun onTouchEvent(event: MotionEvent) {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownAt = System.currentTimeMillis()
                    touchDownX = event.x
                    touchDownY = event.y
                }
                MotionEvent.ACTION_UP -> {
                    val downAt = touchDownAt
                    val duration = if (downAt != 0L) System.currentTimeMillis() - downAt else Long.MAX_VALUE
                    if (duration in 0L..550L) {
                        when {
                            isTouchOnLeftHeadlight(event.x, event.y) -> {
                                // Left headlamp is a dedicated ON control.
                                lightsOn = true
                                headlightsNeedRecolor = true
                            }
                            isTouchOnRightHeadlight(event.x, event.y) -> {
                                // Right headlamp is a dedicated OFF control.
                                lightsOn = false
                            }
                            else -> {
                                // Keep color selection on the rest of the screen unchanged.
                                val current = lampColors.indexOf(lampColor).coerceAtLeast(0)
                                lampColor = lampColors[(current + 1) % lampColors.size]
                                headlightsNeedRecolor = true
                            }
                        }
                    }
                    touchDownAt = 0L
                    drawFrame()
                }
                MotionEvent.ACTION_CANCEL -> {
                    touchDownAt = 0L
                }
            }
            super.onTouchEvent(event)
        }

        private fun isTouchOnLeftHeadlight(touchX: Float, touchY: Float): Boolean =
            isTouchInsideHeadlight(touchX, touchY, leftHeadlightContour())

        private fun isTouchOnRightHeadlight(touchX: Float, touchY: Float): Boolean =
            isTouchInsideHeadlight(touchX, touchY, rightHeadlightContour())

        private fun leftHeadlightContour() = arrayOf(
            PointF(.085f,.528f), PointF(.104f,.527f), PointF(.277f,.540f),
            PointF(.303f,.552f), PointF(.289f,.558f), PointF(.120f,.555f), PointF(.093f,.548f)
        )

        private fun rightHeadlightContour() = arrayOf(
            PointF(.697f,.552f), PointF(.723f,.540f), PointF(.896f,.527f),
            PointF(.915f,.528f), PointF(.907f,.548f), PointF(.880f,.555f), PointF(.711f,.558f)
        )

        private fun isTouchInsideHeadlight(
            touchX: Float,
            touchY: Float,
            polygon: Array<PointF>
        ): Boolean {
            val bitmap = onBitmap ?: return false
            val bounds = surfaceHolder.surfaceFrame
            val canvasWidth = bounds.width().toFloat()
            val canvasHeight = bounds.height().toFloat()
            if (canvasWidth <= 0f || canvasHeight <= 0f) return false

            // Match the exact center-crop transform used by drawFrame().
            val scale = max(canvasWidth / bitmap.width, canvasHeight / bitmap.height)
            val drawnWidth = bitmap.width * scale
            val drawnHeight = bitmap.height * scale
            val offsetX = (canvasWidth - drawnWidth) / 2f
            val offsetY = (canvasHeight - drawnHeight) / 2f
            val nx = (touchX - offsetX) / drawnWidth
            val ny = (touchY - offsetY) / drawnHeight

            var inside = false
            var j = polygon.size - 1
            for (i in polygon.indices) {
                val xi = polygon[i].x
                val yi = polygon[i].y
                val xj = polygon[j].x
                val yj = polygon[j].y
                if ((yi > ny) != (yj > ny) &&
                    nx < (xj - xi) * (ny - yi) / (yj - yi + 0.000001f) + xi) {
                    inside = !inside
                }
                j = i
            }
            return inside
        }

        private fun hasLocationPermission(): Boolean =
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        @Suppress("MissingPermission")
        private fun startLocationUpdates() {
            if (!hasLocationPermission() || locationUpdatesStarted) return
            try {
                // Use the freshest cached fix immediately, then follow the phone as it moves.
                var bestLocation: Location? = null
                for (provider in locationManager.getProviders(true)) {
                    val known = locationManager.getLastKnownLocation(provider) ?: continue
                    if (bestLocation == null || known.time > bestLocation!!.time) bestLocation = known
                }
                bestLocation?.let {
                    currentLatitude = it.latitude
                    currentLongitude = it.longitude
                }
                for (provider in locationManager.getProviders(true)) {
                    locationManager.requestLocationUpdates(provider, 10 * 60 * 1000L, 500f, locationListener, Looper.getMainLooper())
                }
                locationUpdatesStarted = true
                if (currentLatitude != null && (lastUpdate == 0L || System.currentTimeMillis() - lastUpdate >= 30 * 60 * 1000L)) {
                    fetchWeather()
                }
            } catch (_: SecurityException) {
                // Location permission can be revoked while the wallpaper is running.
            } catch (_: IllegalArgumentException) {
                // A device may not expose every location provider.
            }
        }

        private fun fetchWeather() {
            val latitude = currentLatitude ?: return
            val longitude = currentLongitude ?: return
            if (loading) return
            loading = true
            Thread {
                var connection: HttpURLConnection? = null
                try {
                    val endpoint = String.format(
                        Locale.US,
                        "https://api.open-meteo.com/v1/forecast?latitude=%.5f&longitude=%.5f&current=temperature_2m,weather_code&timezone=auto",
                        latitude,
                        longitude
                    )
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
                        if (lastUpdate == 0L) lastUpdate = System.currentTimeMillis() - 25 * 60 * 1000L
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
                    if (lightsOn && headlightsNeedRecolor) {
                        recolorHeadlightsInPlace()
                        headlightsNeedRecolor = false
                    }
                    val sourceBitmap = if (lightsOn) onBitmap else offBitmap
                    val bitmap = sourceBitmap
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

        // Save only the two small headlamp regions. Recolor the original bitmap in-place,
        // so no overlay bitmap, alpha rectangle, or full-size bitmap copy is ever drawn.
        private fun captureOriginalHeadlightPixels() {
            val bitmap = onBitmap ?: return
            val left = Rect((bitmap.width * .075f).toInt(), (bitmap.height * .515f).toInt(),
                (bitmap.width * .315f).toInt(), (bitmap.height * .570f).toInt())
            val right = Rect((bitmap.width * .685f).toInt(), (bitmap.height * .515f).toInt(),
                (bitmap.width * .925f).toInt(), (bitmap.height * .570f).toInt())
            lampPatchWidth = left.width()
            lampPatchHeight = left.height()
            originalLeftPixels = IntArray(left.width() * left.height())
            originalRightPixels = IntArray(right.width() * right.height())
            bitmap.getPixels(originalLeftPixels!!, 0, left.width(), left.left, left.top, left.width(), left.height())
            bitmap.getPixels(originalRightPixels!!, 0, right.width(), right.left, right.top, right.width(), right.height())
        }

        private fun recolorHeadlightsInPlace() {
            val bitmap = onBitmap ?: return
            val leftOriginal = originalLeftPixels ?: return
            val rightOriginal = originalRightPixels ?: return
            val left = Rect((bitmap.width * .075f).toInt(), (bitmap.height * .515f).toInt(),
                (bitmap.width * .315f).toInt(), (bitmap.height * .570f).toInt())
            val right = Rect((bitmap.width * .685f).toInt(), (bitmap.height * .515f).toInt(),
                (bitmap.width * .925f).toInt(), (bitmap.height * .570f).toInt())
            bitmap.setPixels(leftOriginal, 0, left.width(), left.left, left.top, left.width(), left.height())
            bitmap.setPixels(rightOriginal, 0, right.width(), right.left, right.top, right.width(), right.height())
            val target = FloatArray(3)
            Color.colorToHSV(lampColor, target)
            val hsv = FloatArray(3)
            val leftContour = arrayOf(
                PointF(.085f,.528f), PointF(.104f,.527f), PointF(.277f,.540f),
                PointF(.303f,.552f), PointF(.289f,.558f), PointF(.120f,.555f), PointF(.093f,.548f)
            )
            val rightContour = arrayOf(
                PointF(.697f,.552f), PointF(.723f,.540f), PointF(.896f,.527f),
                PointF(.915f,.528f), PointF(.907f,.548f), PointF(.880f,.555f), PointF(.711f,.558f)
            )
            fun inside(px: Int, py: Int, polygon: Array<PointF>): Boolean {
                val nx = px.toFloat() / bitmap.width
                val ny = py.toFloat() / bitmap.height
                var hit = false
                var j = polygon.size - 1
                for (i in polygon.indices) {
                    val xi = polygon[i].x; val yi = polygon[i].y
                    val xj = polygon[j].x; val yj = polygon[j].y
                    if ((yi > ny) != (yj > ny) && nx < (xj - xi) * (ny - yi) / (yj - yi + 0.000001f) + xi) hit = !hit
                    j = i
                }
                return hit
            }
            fun process(rect: Rect, original: IntArray, polygon: Array<PointF>) {
                val changed = original.copyOf()
                for (py in 0 until rect.height()) {
                    for (px in 0 until rect.width()) {
                        val index = py * rect.width() + px
                        val gx = rect.left + px
                        val gy = rect.top + py
                        if (!inside(gx, gy, polygon)) continue
                        val color = original[index]
                        Color.colorToHSV(color, hsv)
                        if (hsv[1] > .29f && hsv[2] > .68f && hsv[0] in 175f..250f) {
                            hsv[0] = target[0]
                            hsv[1] = max(hsv[1], .62f).coerceAtMost(1f)
                            changed[index] = Color.HSVToColor(Color.alpha(color), hsv)
                        }
                    }
                }
                bitmap.setPixels(changed, 0, rect.width(), rect.left, rect.top, rect.width(), rect.height())
            }
            process(left, leftOriginal, leftContour)
            process(right, rightOriginal, rightContour)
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
            try { locationManager.removeUpdates(locationListener) } catch (_: Exception) {}
            offBitmap?.recycle()
            onBitmap?.recycle()
            originalLeftPixels = null
            originalRightPixels = null
            offBitmap = null
            onBitmap = null
            super.onDestroy()
        }
    }
}
