package com.gigaedge.android.settings

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import com.gigaedge.android.R
import com.gigaedge.android.ScreenHeaderHelper
import com.gigaedge.android.models.ModelCatalogParser

class AboutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)
        ScreenHeaderHelper.bind(this, R.string.about_title)

        val versionText = findViewById<TextView>(R.id.aboutVersionText)
        val runtimeText = findViewById<TextView>(R.id.aboutRuntimeText)
        val deviceText = findViewById<TextView>(R.id.aboutDeviceText)
        val androidText = findViewById<TextView>(R.id.aboutAndroidText)
        val abiText = findViewById<TextView>(R.id.aboutAbiText)

        val packageInfo = try {
            packageManager.getPackageInfo(packageName, 0)
        } catch (_: Exception) {
            null
        }
        val versionName = packageInfo?.versionName ?: "?"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (packageInfo?.versionCode ?: 0).toLong()
        }
        versionText.text = getString(R.string.about_version, versionName, versionCode)
        runtimeText.text = getString(R.string.about_runtime, ModelCatalogParser.RUNTIME_LIB_VERSION)
        deviceText.text = getString(R.string.about_device, Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty())
        androidText.text = getString(R.string.about_android, Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SDK_INT)
        abiText.text = getString(R.string.about_abi, Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty())
    }
}
