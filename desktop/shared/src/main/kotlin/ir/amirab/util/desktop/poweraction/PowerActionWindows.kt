package ir.amirab.util.desktop.poweraction

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Kernel32Util
import com.sun.jna.platform.win32.WinNT
import ir.amirab.util.execAndWait

class PowerActionWindows : PowerAction {
    override fun initiate(config: PowerActionConfig): Boolean {
        return when (config.type) {
            PowerActionConfig.Type.Shutdown -> shutdown(config.force)
            PowerActionConfig.Type.Hibernate -> suspend(hibernate = true)
            PowerActionConfig.Type.Sleep -> suspend(hibernate = false)
            PowerActionConfig.Type.ExitApp -> error("the app exits by itself")
        }
    }

    private fun shutdown(force: Boolean): Boolean {
        val command = arrayOf("shutdown", "/s", "/t", "0")
        return execAndWait(command)
    }

    // MyIDM
    @Suppress("FunctionName")
    private interface PowrProf : Library {
        // BOOLEAN SetSuspendState(BOOLEAN bHibernate, BOOLEAN bForce, BOOLEAN bWakeupEventsDisabled)
        fun SetSuspendState(hibernate: Byte, force: Byte, wakeupEventsDisabled: Byte): Byte
    }

    /**
     * MyIDM: sleep or hibernate, the call returns after the PC has woken up again. The process needs the shutdown privilege for it.
     * On PCs with Modern Standby Windows decides itself what "sleep" is.
     */
    private fun suspend(hibernate: Boolean): Boolean {
        val api = Native.load("PowrProf", PowrProf::class.java)
        val result = Advapi32Util.Privilege(WinNT.SE_SHUTDOWN_NAME).enable().use {
            api.SetSuspendState(if (hibernate) 1 else 0, 0, 0)
        }
        if (result.toInt() == 0) {
            val error = Kernel32.INSTANCE.GetLastError()
            throw IllegalStateException(Kernel32Util.formatMessage(error).trim())
        }
        return true
    }
}
