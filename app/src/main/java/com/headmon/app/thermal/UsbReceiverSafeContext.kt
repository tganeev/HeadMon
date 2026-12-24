package com.headmon.app.thermal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

/**
 * Context-обёртка для библиотеки libausbc/USBMonitor.
 *
 * Начиная с Android 14 (targetSdk >= 34) приложения обязаны указывать
 * RECEIVER_EXPORTED или RECEIVER_NOT_EXPORTED при регистрации receiver'а,
 * который не слушает только системные broadcast'ы. USBMonitor регистрирует
 * receiver со своим action'ом через старый двухаргументный registerReceiver,
 * из-за чего приложение падает с SecurityException.
 */
class UsbReceiverSafeContext(base: Context) : ContextWrapper(base) {

    @Suppress("UnspecifiedRegisterReceiverFlag")
    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            super.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            super.registerReceiver(receiver, filter)
        }
    }
}
