package dev.tessera.core

/**
 * When an alert last notified, and whether what it said then still holds. Stored by [AlertCheck.key].
 * [active] stays false for an alert that is true but came too soon after the last one, so that it is not forgotten.
 */
data class AlertState(val active: Boolean, val notifiedAt: Long?)

/** One alert of a template against the current data. [active] is null when a value it needs is missing. */
data class AlertCheck(val key: String, val active: Boolean?, val title: String, val message: String, val everyMinutes: Int)

object Alerts {
    /** [scope] keeps apart two templates that hold the same alert. Pass the id of the saved template. */
    fun check(
        scope: String,
        template: WidgetTemplate,
        data: Map<String, SourceSnapshot>,
        format: FormatContext,
        failed: Set<String> = emptySet(),
    ): List<AlertCheck> {
        val values = template.scope(data, format, failed)
        fun text(value: String) = BoundText.parse(value).render(values, format)
        return template.alerts.mapIndexed { i, alert ->
            // The words of an alert can change without it being news again, but two alerts may wait for the same thing.
            val same = template.alerts.take(i).count { it.condition == alert.condition }
            AlertCheck(
                key = "$scope:" + sha256("$same ${alert.condition}"),
                active = Expression.parse(alert.condition).test(values, format),
                title = text(alert.title.orEmpty()).ifBlank { template.name },
                message = text(alert.message),
                everyMinutes = alert.everyMinutes,
            )
        }
    }

    data class Decision(val state: AlertState, val notify: Boolean)

    /** What to store, and whether to notify, given what was stored last time. */
    fun decide(check: AlertCheck, last: AlertState?, now: Long): Decision {
        val before = last ?: AlertState(active = false, notifiedAt = null)
        val active = check.active ?: return Decision(before, notify = false)
        val waited = before.notifiedAt.let { it == null || now < it || now - it >= check.everyMinutes * 60_000L }
        val notify = active && !before.active && waited
        return Decision(AlertState(active && (before.active || notify), if (notify) now else before.notifiedAt), notify)
    }
}
