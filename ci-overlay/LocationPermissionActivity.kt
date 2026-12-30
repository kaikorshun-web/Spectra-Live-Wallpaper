package com.sanek.spectralive

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings

class LocationPermissionActivity : Activity() {
    private var waitingForBackgroundSetting = false
    private var settingsLaunched = false
    private var pickerOpened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (hasForegroundLocation()) continueSetup()
        else requestPermissions(
            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            REQUEST_FOREGROUND
        )
    }

    override fun onResume() {
        super.onResume()
        if (waitingForBackgroundSetting && settingsLaunched) {
            waitingForBackgroundSetting = false
            openWallpaperPicker()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_FOREGROUND) {
            if (hasForegroundLocation()) continueSetup() else openWallpaperPicker()
        }
    }

    private fun hasForegroundLocation(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasBackgroundLocation(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun continueSetup() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocation()) {
            waitingForBackgroundSetting = true
            AlertDialog.Builder(this)
                .setTitle("Погода по твоему местоположению")
                .setMessage("Чтобы обои могли обновлять погоду в фоне, разреши доступ к местоположению «Всегда» в настройках приложения. Если оставить доступ только во время использования, обновление может ограничиваться Android.")
                .setPositiveButton("Открыть настройки") { _, _ ->
                    settingsLaunched = true
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Пока пропустить") { _, _ -> openWallpaperPicker() }
                .setOnCancelListener { openWallpaperPicker() }
                .show()
        } else openWallpaperPicker()
    }

    private fun openWallpaperPicker() {
        if (pickerOpened) return
        pickerOpened = true
        try {
            startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@LocationPermissionActivity, SpectraWallpaperService::class.java)
                )
            })
        } finally {
            finish()
        }
    }

    companion object {
        private const val REQUEST_FOREGROUND = 4102
    }
}