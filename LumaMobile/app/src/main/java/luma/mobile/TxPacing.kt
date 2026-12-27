package luma.mobile

internal class TxPacing {
    private var idleAt=0L
    fun input(now:Long) { idleAt=now+1200 }
    fun busy(now:Long)=now<idleAt

    // 76.25 ms on air plus receiver recovery and BLE jitter. Never catch up
    // by sending a burst when a write took longer than one interval.
    fun remaining(start:Long,now:Long)=(110L-(now-start)).coerceAtLeast(0L)
}
