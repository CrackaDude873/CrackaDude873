package com.roadwatch.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicInteger

/** Sends SMS silently in the background and reports delivery-to-network status to [log]. */
class SmsAlerter(private val context: Context, private val log: EventLog) {

    private val requestCodes = AtomicInteger(1)

    private val sentReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val to = intent.getStringExtra(EXTRA_TO)
            if (resultCode == android.app.Activity.RESULT_OK) {
                log.add("SMS sent to $to")
            } else {
                log.add("SMS FAILED to $to (code $resultCode)")
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            context, sentReceiver, IntentFilter(ACTION_SENT), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun send(recipients: List<String>, text: String) {
        if (recipients.isEmpty()) {
            log.add("No phone number configured – SMS skipped")
            return
        }
        val sms = context.getSystemService(SmsManager::class.java)
        if (sms == null) {
            log.add("SmsManager unavailable – SMS skipped")
            return
        }
        for (to in recipients) {
            try {
                val sentIntent = PendingIntent.getBroadcast(
                    context, requestCodes.getAndIncrement(),
                    Intent(ACTION_SENT).setPackage(context.packageName).putExtra(EXTRA_TO, to),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
                )
                val parts = sms.divideMessage(text)
                if (parts.size <= 1) {
                    sms.sendTextMessage(to, null, text, sentIntent, null)
                } else {
                    val intents = ArrayList<PendingIntent?>(parts.size).apply {
                        add(sentIntent); repeat(parts.size - 1) { add(null) }
                    }
                    sms.sendMultipartTextMessage(to, null, parts, intents, null)
                }
            } catch (e: Exception) {
                log.add("SMS error to $to: ${e.message}")
            }
        }
    }

    fun close() {
        runCatching { context.unregisterReceiver(sentReceiver) }
    }

    companion object {
        private const val ACTION_SENT = "com.roadwatch.app.SMS_SENT"
        private const val EXTRA_TO = "to"
    }
}
