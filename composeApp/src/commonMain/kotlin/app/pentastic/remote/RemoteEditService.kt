package app.pentastic.remote

import kotlinx.coroutines.flow.StateFlow

interface RemoteEditService {
    fun start(): String
    fun stop()
    val isRunning: StateFlow<Boolean>
    val url: StateFlow<String>
}
