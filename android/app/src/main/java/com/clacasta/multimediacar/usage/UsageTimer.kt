package com.clacasta.multimediacar.usage

import android.content.Context

/** Límite de uso guardado en preferencias: sobrevive a cerrar la app y a reiniciar. */
object UsageTimer {

    private const val PREFS = "usage"
    private const val KEY_LIMIT = "limit_ms"
    private const val KEY_USED = "used_ms"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): UsageBudget {
        val p = prefs(context)
        return UsageBudget(p.getLong(KEY_LIMIT, 0L), p.getLong(KEY_USED, 0L))
    }

    private fun save(context: Context, budget: UsageBudget) {
        prefs(context).edit()
            .putLong(KEY_LIMIT, budget.limitMs)
            .putLong(KEY_USED, budget.usedMs)
            .apply()
    }

    /** Fija un límite nuevo y empieza a contar desde cero. 0 = sin límite. */
    fun setLimit(context: Context, limitMs: Long) = save(context, UsageBudget(limitMs.coerceAtLeast(0L), 0L))

    /** Suma uso y devuelve el estado resultante. */
    fun addUsage(context: Context, ms: Long): UsageBudget {
        val before = load(context)
        val after = before.plus(ms)
        if (after != before) save(context, after)
        return after
    }

    fun isExhausted(context: Context) = load(context).isExhausted
}
