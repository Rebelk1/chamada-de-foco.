package br.foco.chamada

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action == Scheduler.ACTION_FIRE) {
            val id = intent.getStringExtra("id") ?: return
            Scheduler.rescheduleAll(c)
            if (Store.item(c, id) == null) return
            RingService.start(c, id, test = false)
        } else {
            Scheduler.rescheduleAll(c)
        }
    }
}
