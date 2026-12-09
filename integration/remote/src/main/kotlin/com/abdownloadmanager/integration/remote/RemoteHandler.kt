package com.abdownloadmanager.integration.remote

/**
 * MyIDM: what the phone page may do in the app (D-036). Implemented by the desktop app. Nothing here deletes files or
 * changes settings other than the global speed limit.
 */
interface RemoteHandler {
    fun state(): RemoteState

    /** hands the links to the app like a silent browser add; the app checks the links itself */
    suspend fun add(request: RemoteAddRequest): RemoteAddResult

    /** @return false when there is no such download */
    suspend fun pause(id: Long): Boolean

    /** @return false when there is no such download */
    suspend fun resume(id: Long): Boolean

    /** @return false when there is no such queue */
    suspend fun startQueue(id: Long): Boolean

    /** @return false when there is no such queue */
    suspend fun stopQueue(id: Long): Boolean

    /** stops all queues and downloads */
    suspend fun stopAll()

    fun setSpeedLimit(limit: RemoteSpeedLimit)
}
