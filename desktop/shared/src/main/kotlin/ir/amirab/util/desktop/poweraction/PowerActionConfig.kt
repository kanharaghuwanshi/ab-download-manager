package ir.amirab.util.desktop.poweraction

data class PowerActionConfig(
    val type: Type,
    val force: Boolean,
) {
    enum class Type {
        Shutdown,
        Hibernate,
        Sleep,

        // MyIDM: only closes the app, done by the app itself
        ExitApp,
    }
}

interface ContainsPowerActionConfigOnFinish {
    fun getPowerActionConfigOnFinish(): PowerActionConfig?
}
