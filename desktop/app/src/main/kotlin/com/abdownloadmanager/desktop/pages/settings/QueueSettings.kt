package com.abdownloadmanager.desktop.pages.settings

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.DayOfWeekConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.TimeConfigurable
import com.abdownloadmanager.shared.util.EmptyStringSource
import com.abdownloadmanager.shared.util.asToggledStringSource
import com.abdownloadmanager.shared.util.queue.QueueOptionsStorage
import ir.amirab.downloader.queue.ScheduleTimes
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.desktop.poweraction.PowerActionConfig
import ir.amirab.util.flow.mapStateFlow
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** MyIDM: settings of all queues, and the choice of a power action */
object QueueSettings {
    fun globalScheduler(storage: QueueOptionsStorage): ConfigurableGroup {
        val schedule = storage.globalSchedule
        fun <T> part(get: (ScheduleTimes) -> T, set: ScheduleTimes.(T) -> ScheduleTimes) =
            schedule.mapTwoWayStateFlow(map = get, unMap = set)

        val startEnabled = part({ it.enabledStartTime }, { copy(enabledStartTime = it) })
        val endEnabled = part({ it.enabledEndTime }, { copy(enabledEndTime = it) })
        return ConfigurableGroup(
            groupTitle = MutableStateFlow(Res.string.global_scheduler.asStringSource()),
            mainConfigurable = BooleanConfigurable(
                title = Res.string.global_scheduler.asStringSource(),
                description = Res.string.global_scheduler_description.asStringSource(),
                backedBy = part(
                    { it.enabledStartTime || it.enabledEndTime },
                    { copy(enabledStartTime = it, enabledEndTime = it) },
                ),
                describe = { it.asToggledStringSource() },
            ),
            nestedVisible = schedule.mapStateFlow { it.enabledStartTime || it.enabledEndTime },
            nestedConfigurable = listOf(
                DayOfWeekConfigurable(
                    Res.string.queue_active_days.asStringSource(),
                    Res.string.queue_active_days_description.asStringSource(),
                    backedBy = part({ it.daysOfWeek }, { copy(daysOfWeek = it) }),
                    validate = { it.isNotEmpty() },
                    describe = { EmptyStringSource },
                ),
                BooleanConfigurable(
                    Res.string.queue_scheduler_enable_auto_start_time.asStringSource(),
                    description = EmptyStringSource,
                    backedBy = startEnabled,
                    describe = { EmptyStringSource },
                ),
                TimeConfigurable(
                    Res.string.queue_scheduler_auto_start_time.asStringSource(),
                    EmptyStringSource,
                    backedBy = part({ it.startTime }, { copy(startTime = it) }),
                    describe = { EmptyStringSource },
                    visible = startEnabled,
                ),
                BooleanConfigurable(
                    Res.string.queue_scheduler_enable_auto_stop_time.asStringSource(),
                    description = EmptyStringSource,
                    backedBy = endEnabled,
                    describe = { EmptyStringSource },
                ),
                TimeConfigurable(
                    Res.string.queue_scheduler_auto_stop_time.asStringSource(),
                    EmptyStringSource,
                    backedBy = part({ it.endTime }, { copy(endTime = it) }),
                    describe = { EmptyStringSource },
                    visible = endEnabled,
                ),
            ),
        )
    }

    fun queueDoneNotification(storage: QueueOptionsStorage) = BooleanConfigurable(
        title = Res.string.queue_done_notification.asStringSource(),
        description = Res.string.queue_done_notification_description.asStringSource(),
        backedBy = storage.notifyWhenQueueIsDone,
        describe = { it.asToggledStringSource() },
    )

    fun nameOf(type: PowerActionConfig.Type?): StringSource = when (type) {
        null -> Res.string.power_action_nothing
        PowerActionConfig.Type.Shutdown -> Res.string.power_action_shutdown
        PowerActionConfig.Type.Sleep -> Res.string.power_action_sleep
        PowerActionConfig.Type.Hibernate -> Res.string.power_action_hibernate
        PowerActionConfig.Type.ExitApp -> Res.string.power_action_exit_app
    }.asStringSource()

    /** the old "shut down when done" switch, now with a choice */
    fun powerActionOnCompletion(
        description: StringSource,
        backedBy: MutableStateFlow<PowerActionConfig.Type?>,
    ) = EnumConfigurable(
        title = Res.string.power_action_on_completion.asStringSource(),
        description = description,
        backedBy = backedBy,
        possibleValues = listOf(null) + PowerActionConfig.Type.entries,
        itemTitle = ::nameOf,
    )
}
