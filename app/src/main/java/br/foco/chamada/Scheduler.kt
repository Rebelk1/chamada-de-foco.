package br.foco.chamada

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import java.util.Calendar

/** Agenda os alarmes exatos de cada horário cadastrado. */
object Scheduler {
    const val ACTION_FIRE = "br.foco.chamada.FIRE"

    private fun pending(c: Context, id: String, code: Int): PendingIntent {
        val i = Intent(c, AlarmReceiver::class.java).setAction(ACTION_FIRE).putExtra("id", id)
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun rescheduleAll(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        for (code in Store.codes(c)) {
            code.toIntOrNull()?.let { am.cancel(pending(c, "", it)) }
        }
        val codes = mutableSetOf<String>()
        for (it in Store.items(c)) {
            if (!it.optBoolean("on", true)) continue
            val id = it.optString("id")
            val t = nextTime(it.optString("time"), it.optJSONArray("days")) ?: continue
            val code = ("i$id").hashCode()
            set(c, am, t, pending(c, id, code))
            codes.add(code.toString())
        }
        Store.setCodes(c, codes)
    }

    fun snooze(c: Context, id: String, minutes: Int) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        set(c, am, System.currentTimeMillis() + minutes * 60_000L, pending(c, id, ("s$id").hashCode()))
    }

    private fun set(c: Context, am: AlarmManager, t: Long, pi: PendingIntent) {
        val show = PendingIntent.getActivity(
            c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
            } else {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(t, show), pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
        }
    }

    /** Dias no formato do app: 0 = domingo ... 6 = sábado. */
    fun nextTime(time: String, days: JSONArray?): Long? {
        if (days == null || days.length() == 0) return null
        val parts = time.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val set = (0 until days.length()).map { days.optInt(it, -1) }.toSet()
        val now = System.currentTimeMillis()
        for (k in 0..7) {
            val cal = Calendar.getInstance()
            cal.add(Calendar.DAY_OF_YEAR, k)
            cal.set(Calendar.HOUR_OF_DAY, h)
            cal.set(Calendar.MINUTE, m)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val dow = cal.get(Calendar.DAY_OF_WEEK) - 1
            if (cal.timeInMillis > now + 1000 && dow in set) return cal.timeInMillis
        }
        return null
    }
}
