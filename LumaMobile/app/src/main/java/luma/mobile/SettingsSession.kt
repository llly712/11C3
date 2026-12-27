package luma.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class Group(val label: String, val keys: List<Int>) {
    Root("设置", emptyList()),
    Info("设备信息", infoKeys),
    Light("灯光设置", lightKeys),
    Motor("振动与反馈", motorKeys),
    Power("电池与休眠", powerKeys),
    Radio("无线与互动", radioKeys)
}

/** A session is bound to a single device. No values are inferred on failed reads. */
internal class SettingsSession(val ble: Ble, private val scope: CoroutineScope) {
    private val address = ble.state.value.address
    private val operations = Mutex()
    private var clearMessage: Job? = null
    var params by mutableStateOf<Map<Int,ByteArray>>(emptyMap())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var saved by mutableStateOf(false)
        private set
    var revision by mutableStateOf(0)
        private set

    private fun connected() {
        check(ble.state.value.ready && ble.state.value.address == address) { "连接已变化" }
    }

    private suspend fun read(k: Int): ByteArray {
        connected()
        return checkedValue(k,ble.readKey(k)).also {
            if(k in 0x3a..0x40) ble.cacheScene(k,it)
        }
    }

    suspend fun refresh(group: Group) = operations.withLock {
        readPage(group)
    }

    private suspend fun readPage(group: Group) {
        error = null
        params = emptyMap()
        try {
            connected()
            if(group == Group.Root || group == Group.Info || group == Group.Power || group == Group.Radio)
                ble.refresh()
            if(group==Group.Info) ble.readScan()
            val values = group.keys.associateWith { read(it) }.toMutableMap()
            val optional=when(group) {
                Group.Light -> listOf(0x3a)
                Group.Power -> listOf(0x3f,0x3e,0x19)
                Group.Radio -> listOf(0x40)
                else -> emptyList()
            }
            for(k in optional) {
                try { values[k]=read(k) }
                catch(e: IllegalArgumentException) { break } // v18 replies with a zero-length value
            }
            params = values
        } catch(e: CancellationException) {
            throw e
        } catch(e: Exception) {
            error = "未能读取设置，请重试"
        }
    }

    fun number(k: Int) = params.getValue(k).number(k)

    fun set(k: Int, value: Int) {
        val data = if(params.getValue(k).size == 2) word(value) else octets(value)
        batch(mapOf(k to data))
    }

    fun event(flag: Int, on: Boolean) {
        val edits = mutableMapOf(2 to octets(newMask(number(2),flag,on)))
        // A second gate must be on to enable nearby. Keep its value when disabling the event.
        if (flag == 32 && on) edits[0x2c] = octets(1)
        batch(edits)
    }

    fun batch(edits: Map<Int,ByteArray>) {
        if (busy) return
        val original = params
        if(edits.all { (k,v) -> v.contentEquals(original[k]) }) return
        // Keep the user's chosen position until the verified write finishes.
        params = original + edits
        action {
            // Navigating away should not split a group update. Never resume a disconnected write.
            withContext(NonCancellable) {
                saveEdits(original,edits,::read) { k,v ->
                    connected()
                    ble.writeKey(k,v)
                    if(k in 0x3a..0x40) ble.cacheScene(k,v)
                    if((k==0x33 || k==0x3e) && 0x3f in params)
                        params = params + (0x3f to read(0x3f))
                }
            }
        }
    }

    fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        clearMessage?.cancel()
        saved = false
        scope.launch {
            try {
                operations.withLock {
                    connected()
                    block()
                    saved = true
                    clearMessage = scope.launch { delay(1400); saved = false }
                }
            } catch(e: CancellationException) {
                throw e
            } catch(e: Exception) {
                // A batch may have partially succeeded. Discard the baseline and fetch again.
                params = emptyMap()
                error = "未能确认更改，请重新读取"
                revision++
            } finally {
                busy = false
            }
        }
    }
}
