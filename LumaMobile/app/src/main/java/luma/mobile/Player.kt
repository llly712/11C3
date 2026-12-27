package luma.mobile

import android.app.*
import android.content.*
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.util.UUID

internal data class Song(val id:String, val title:String, val favorite:Boolean = false, val channel:Int = 0)

class Player(context:Context, internal val ble:Ble) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val prefs = app.getSharedPreferences("scores",Context.MODE_PRIVATE)
    private fun file(id:String) = File(app.filesDir,"$id.csv")
    private fun entry(id:String) = Song(id,prefs.getString("n$id",id)!!,prefs.getBoolean("f$id",false),prefs.getInt("c$id",0))
    internal var library by mutableStateOf((demoScores.keys + prefs.getStringSet("ids", emptySet())!!).map(::entry))
        private set
    internal var current by mutableStateOf(library.first())
        private set
    internal var score by mutableStateOf(demoScores.values.first())
        private set
    internal val state = ble.state
    var playing by mutableStateOf(false)
        private set
    var rgb by mutableStateOf<Int?>(null)
        private set
    internal var position by mutableIntStateOf(0)
        private set
    internal var speed by mutableFloatStateOf(1f)
    internal var repeat by mutableStateOf(false)
    internal var level by mutableIntStateOf(100)
    internal var message by mutableStateOf<String?>(null)
    internal var loading by mutableStateOf(false)
        private set
    private var job:Job? = null
    private var sent:Int? = null
    private var lastCue=-1
    private var pulse:Pulse?=null
    private var session:String? = null
    private val service = Intent(app,ScoreService::class.java)
    private var seeking = false
    internal var draft by mutableStateOf<ScoreDraft?>(null)
    internal fun edit(new:Boolean=false,multi:Boolean=false) {
        if (loading) return
        val at = if(new) 0 else score.index(position).coerceAtLeast(0)
        stop()
        draft = if(new) ScoreDraft(null,blankScore(multi),0) else ScoreDraft(current,score,at)
    }
    internal fun saveDraft(d:ScoreDraft,copy:Boolean) {
        if (loading || d.title.isBlank()) return
        val original=d.original
        val create=copy || original==null || original.id in demoScores
        val song=(if(create) Song(UUID.randomUUID().toString(),"") else requireNotNull(original))
            .copy(title=d.title.trim().take(50),channel=d.channel)
        val edited = d.data
        scope.launch {
            loading=true
            try {
                val saved=withContext(Dispatchers.IO) {
                    val temp=File.createTempFile("score",".tmp",app.filesDir)
                    try {
                        temp.writer().use { edited.encode(it,false) }
                        val checked=ScoreCsv.read(temp.reader())
                        java.nio.file.Files.move(temp.toPath(),file(song.id).toPath(),
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                        checked
                    } finally { temp.delete() }
                }
                if(create) library=library+song
                save(song)
                saveIds()
                open(song,saved)
                draft=null
                message="已保存到我的灯谱"
            } catch (_:Exception) { message="未能保存，草稿已保留" }
            finally { loading=false }
        }
    }
    internal fun export(uri:Uri,data:Score) {
        if (loading) return
        val track=draft?.channel ?: current.channel
        scope.launch {
            loading=true
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(app.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { data.encode(it,true,track) }
                }
                message="已导出 CSV"
            } catch (e:Exception) {
                message=if(e is IllegalArgumentException && e.message?.startsWith("渐变")==true) e.message else "导出失败，请检查保存位置"
            } finally { loading=false }
        }
    }

    init {
        scope.launch {
            state.map { if (it.ready && !it.rf && !it.low && !it.finding) it.address else null }
                .distinctUntilChanged().collect { address ->
                    if (session != null && address != session) stop()
                }
        }
    }

    private fun save(song:Song) {
        library = library.map { if (it.id == song.id) song else it }
        if (song.id == current.id) current = song
        val id = song.id
        prefs.edit().putString("n$id",song.title).putBoolean("f$id",song.favorite).putInt("c$id",song.channel).apply()
    }
    internal fun rename(song:Song,title:String) = save(song.copy(title=title.trim().take(50).ifBlank { song.title }))
    internal fun favorite(song:Song) = save(song.copy(favorite=!song.favorite))
    internal fun channel(channel:Int) {
        save(current.copy(channel=channel))
        lastCue=score.index(position)
        if (playing) send()
    }
    private fun saveIds() {
        prefs.edit().putStringSet("ids",library.map { it.id }.filterNot { it in demoScores }.toSet()).apply()
    }
    internal fun delete(song:Song) {
        if (loading || song.id in demoScores) return
        library = library.filterNot { it.id == song.id }
        if (current.id == song.id) select(library.first())
        saveIds()
        prefs.edit().remove("n${song.id}").remove("f${song.id}").remove("c${song.id}").apply()
        scope.launch(Dispatchers.IO) { file(song.id).delete() }
    }

    private fun open(song:Song, data:Score) {
        stop()
        current = song
        score = data
    }
    internal fun select(song:Song, editAfter:Boolean=false) {
        if (loading) return
        if(song.id == current.id) {
            if(editAfter) edit()
            return
        }
        scope.launch {
            loading = true
            try {
                val data = demoScores[song.id] ?: withContext(Dispatchers.IO) {
                    ScoreCsv.read(file(song.id).reader())
                }
                open(library.first { it.id == song.id },data)
                if(editAfter) {
                    loading=false
                    edit()
                }
            } catch (_:Exception) { message = "无法打开灯谱，请重新导入" }
            finally { loading = false }
        }
    }
    internal fun importCsv(uri:Uri) {
        if (loading) return
        scope.launch {
            loading = true
            val id = UUID.randomUUID().toString()
            try {
                val (title,data) = withContext(Dispatchers.IO) {
                    val resolver = app.contentResolver
                    val name = runCatching {
                        resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    }.getOrNull()?.substringBeforeLast('.')?.trim()?.take(50).orEmpty().ifBlank { "新灯谱" }
                    val input = resolver.openInputStream(uri) ?: error("无法读取")
                    input.use {
                        file(id).outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= 16*1024*1024) { "文件超过 16 MB" }
                                output.write(buffer,0,count)
                            }
                        }
                    }
                    name to ScoreCsv.read(file(id).reader())
                }
                val song = Song(id,title)
                library = library + song
                save(song)
                saveIds()
                open(song,data)
            } catch (e:Exception) {
                withContext(Dispatchers.IO) { file(id).delete() }
                message = if (e is IllegalArgumentException && (e.message?.firstOrNull()?.code ?: 0) in 0x4e00..0x9fff) e.message else "请检查 CSV 文件格式"
            } finally { loading = false }
        }
    }
    private fun send() {
        val s = state.value
        if (!playing || !s.ready || (!s.power && !s.tx) || s.rf || s.low || s.finding || s.address != session) return
        val index=score.index(position)
        val entering=index!=lastCue
        if(entering){
            pulse?.cancel()
            lastCue=index
            pulse=if(s.tx && !seeking && position<score.duration) score.cues.getOrNull(index)?.vibration?.takeIf{it>0}?.let(::Pulse) else null
        }
        val color = mixRgb(0,score.color(position,current.channel),level / 100.0)
        if(!s.tx && score.labels.isNotEmpty()) {
            val function=score.cues.getOrNull(score.index(position))?.functions?.getOrNull(current.channel) ?: 0
            val word=Wire.d8Word(color,function)
            rgb=Wire.d8Color(word)
            ble.scoreFrame(color,function)
        } else if (sent != color || entering && pulse!=null) {
            rgb = color
            if(s.tx) ble.txUpdate(color,0,s.brightness,true,pulse=pulse) else ble.color(color)
            sent = color
        }
    }
    internal fun seek(ms:Int, dragging:Boolean) {
        pulse?.cancel()
        seeking = dragging
        position = ms.coerceIn(0,score.duration)
        lastCue=score.index(position)
        if (playing) send()
    }
    internal fun play() {
        if (playing || loading) return
        val s = state.value
        if (!s.ready || s.rf || s.low || s.finding) {
            message = when {
                s.rf -> "请先在控制页恢复本地控制"
                s.low -> "电量不足，请先充电"
                s.finding -> "请先结束查找"
                else -> "请先连接荧光棒"
            }
            return
        }
        if (!s.simulated) {
            ScoreService.owner = this
            try { app.startForegroundService(service) }
            catch (_:RuntimeException) {
                ScoreService.owner = null
                message = "后台播放受限，请保持屏幕开启"
            }
        }
        if (!s.power && !s.tx) ble.power(true)
        session = s.address
        if (position == score.duration) { position = 0;lastCue=-1 }
        playing = true
        sent = null
        job = scope.launch(Dispatchers.Default) {
            if (!s.power && !s.tx) {
                val connected = withTimeoutOrNull(5000L) {
                    state.first { it.power || !it.ready || it.address != s.address }
                }
                if (connected?.power != true) {
                    withContext(Dispatchers.Main.immediate) { stop() }
                    return@launch
                }
            }
            // The monotonic clock, not animation frames or completed GATT writes, drives playback.
            var deadline = SystemClock.elapsedRealtimeNanos()
            val clock = Playhead(deadline)
            while (isActive) {
                withContext(Dispatchers.Main.immediate) {
                    val now = SystemClock.elapsedRealtimeNanos()
                    val previous=position
                    position = clock.advance(now,position,speed,score.duration,repeat,seeking)
                    if(!seeking && position<previous) lastCue=-1
                    if (!seeking) {
                        send()
                        if (position == score.duration && !repeat) pause()
                    }
                }
                val now = SystemClock.elapsedRealtimeNanos()
                deadline = (deadline + 33333333L).coerceAtLeast(now)
                delay(((deadline-now)/1000000).coerceAtLeast(1L))
            }
        }
    }
    internal fun pause() {
        pulse?.cancel()
        playing = false
        job?.cancel()
        job = null
        if (ScoreService.owner === this) {
            ScoreService.owner = null
            app.stopService(service)
        }
    }
    fun stop() {
        pause()
        lastCue=-1
        position = 0
        session = null
        rgb = null
        seeking = false
    }
}

class ScoreService:Service() {
    companion object { internal var owner:Player? = null }
    private var wake:PowerManager.WakeLock? = null
    override fun onBind(intent:Intent?) = null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val player = owner
        if (player == null || intent?.action == "stop") {
            player?.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val channel = "score"
            requireNotNull(getSystemService(NotificationManager::class.java))
                .createNotificationChannel(NotificationChannel(channel,"灯谱播放",NotificationManager.IMPORTANCE_LOW))
            val stop = PendingIntent.getService(this,1,Intent(this,ScoreService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
            val note = Notification.Builder(this,channel)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(player.current.title)
                .setContentText("正在播放灯谱")
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null,"停止",stop).build())
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                note.setContentIntent(PendingIntent.getActivity(this,2,it,PendingIntent.FLAG_IMMUTABLE))
            }
            startForeground(207,note.build())
            if (wake == null) {
                wake = requireNotNull(getSystemService(PowerManager::class.java))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Luma:Score")
                    .apply { acquire(6 * 3600000L) }
            }
        } catch (_:RuntimeException) {
            owner = null
            player.message = "后台播放受限，请保持屏幕开启"
            stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        wake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
