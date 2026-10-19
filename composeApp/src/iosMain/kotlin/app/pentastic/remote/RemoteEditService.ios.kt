package app.pentastic.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

actual fun generateQrMatrix(content: String, size: Int): List<String>? = null

class IosRemoteEditService : RemoteEditService {
    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    private val _url = MutableStateFlow("")
    override val url: StateFlow<String> = _url.asStateFlow()

    override fun start(): String = ""
    override fun stop() {}
}
