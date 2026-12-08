package com.focusguard.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object AppNameResolver {
    fun getAppLabel(context: Context, packageName: String?): String {
        if (packageName.isNullOrBlank()) return "تطبيق غير معروف"
        return try {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString().trim().ifEmpty { packageName }
        } catch (_: Exception) {
            packageName
        }
    }
}
