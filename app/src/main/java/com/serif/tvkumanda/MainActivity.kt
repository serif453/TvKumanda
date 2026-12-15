package com.serif.tvkumanda

import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.util.Locale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import java.util.concurrent.Executors

// Android tuş kodları
object Keys {
    const val UP = 19; const val DOWN = 20; const val LEFT = 21; const val RIGHT = 22
    const val OK = 23; const val BACK = 4; const val HOME = 3; const val MENU = 82
    const val VOL_UP = 24; const val VOL_DOWN = 25; const val MUTE = 164; const val POWER = 26
    const val CH_UP = 166; const val CH_DOWN = 167; const val ASSIST = 231
    const val PREV = 88; const val PLAY_PAUSE = 85; const val NEXT = 87
    const val DEL = 67; const val ENTER = 66
    const val INPUT = 178 // KEYCODE_TV_INPUT: TV'nin giriş kaynağı menüsü
    fun digit(n: Int) = 7 + n // KEYCODE_0 = 7
}

enum class ConnState { IDLE, CONNECTING, CONNECTED, ERROR }

class MainActivity : ComponentActivity() {

    // İki bağımsız bağlantı yöntemi; hangisinin kullanılacağını kullanıcı seçer
    private lateinit var adb: TvRemote
    private lateinit var atv: AtvRemote
    private var method by mutableStateOf(ConnMethod.ADB)
    private val remote: RemoteLink get() = if (method == ConnMethod.STANDARD) atv else adb
    private var pairing by mutableStateOf(false)
    private var pairingError by mutableStateOf("")
    private var currentIp = ""
    private var savedTvs by mutableStateOf<List<SavedTv>>(emptyList())
    private lateinit var prefs: android.content.SharedPreferences

    // Sesli komut
    private var micActive by mutableStateOf(false)
    private var micLevel: Float
        get() = LiveUi.micLevel
        set(v) { LiveUi.micLevel = v }
    @Volatile private var micStop = false
    private var recognizer: SpeechRecognizer? = null
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMic() else toast("Sesli komut için mikrofon izni gerekli")
    }
    // Tuşlar sırayla gitsin diye tek iş parçacığı
    private val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = MainScope()

    private var state by mutableStateOf(ConnState.IDLE)
    private var message by mutableStateOf("Bağlı değil")
    private var tvName by mutableStateOf("")
    private var fastMode by mutableStateOf(false)
    private var apps by mutableStateOf<List<TvApp>>(emptyList())
    private var nowPlaying: NowPlaying?
        get() = LiveUi.nowPlaying
        set(v) { LiveUi.nowPlaying = v }
    private var volume by mutableStateOf<Int?>(null)
    private var volumeMax by mutableStateOf(100)
    private var muted by mutableStateOf<Boolean?>(null)
    private var volumeJob: Job? = null
    private var volumeTick by mutableStateOf(0)

    // ---- Bağlantı kararlılığı (5 Kasım 2026, Serif) ----
    /** Her bağlanma denemesinin numarası: eski bir denemenin geç gelen sonucu yenisinin durumunu ezmez. */
    private var connGen = 0
    /** Bağlantı ağ yüzünden koptu: Wi-Fi geri gelince ya da uygulama öne gelince kendiliğinden yeniden bağlanılır. */
    private var lostByNetwork = false
    /** Son başarılı gönderim (ms); yakın zamanda tuş gittiyse nabız atlanır (bağlantının canlı olduğu zaten belli). */
    @Volatile private var lastSendAt = 0L
    private var pulseRunning = false

    // Standart moddaki tam ekran yazma ekranı
    private var typing by mutableStateOf(false)
    private var typingSeed by mutableStateOf("")
    private var typingSeedTick by mutableStateOf(0)
    private var typingHint by mutableStateOf("")
    private var imeReady by mutableStateOf(false)
    @Volatile private var liveText = ""

    // Cast (TV'nin yerleşik Chromecast'i)
    private val castClient = CastClient()
    private lateinit var mediaServer: MediaServer
    private var cast by mutableStateOf(CastUi())
    private var castPollJob: Job? = null
    private val castIo = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var pendingKind = MediaKind.VIDEO
    /** Oynatmanın başlatıldığı klasör/albüm (önceki/sonraki ve otomatik geçiş için). */
    private var playlist: List<MediaItem> = emptyList()
    private var playIndex = -1
    private var playAlbumId: Long? = null
    private var castStepTick = 0
    private var castVolumeKnown = -1f
    // Müzikte tekrar/karıştır (seçim hatırlanır)
    private var repeatMode by mutableStateOf(MusicRepeat.ALL)
    private var shuffle by mutableStateOf(false)
    // Bildirim/kilit ekranı kontrolleri
    private var mediaSession: android.media.session.MediaSession? = null
    private var volumeProvider: android.media.VolumeProvider? = null
    private lateinit var thumbLib: MediaLibrary
    private var notifKey = ""
    private var artFor: android.net.Uri? = null
    private var artBitmap: android.graphics.Bitmap? = null
    // "Paylaş" ile gelen dosyalar (bağlantı kurulunca oynatılır)
    private var castTabTick by mutableStateOf(0)
    // DLNA (deneysel)
    private lateinit var dlnaClient: DlnaClient
    private var dlnaUi by mutableStateOf(DlnaUi())
    private var selectedRoute = CastRoute.CHROMECAST
    private var dlnaSawPlaying = false
    // Chromecast alıcısı (boşsa bağlı TV)
    private var ccUi by mutableStateOf(CcUi())
    private var ccDiscovery: TvDiscovery? = null
    private var ccSearchJob: Job? = null
    // Fotoğraf slayt gösterisi
    private var slideshow = false
    private var slideSec = 5
    private var slideJob: Job? = null
    // Kaldığın yerden devam (video)
    private var currentUri: android.net.Uri? = null
    private var currentMime: String? = null
    /** Her yayın denemesinin numarası: durdurulan ya da yerine yenisi başlayan hazırlık yarıda bırakılır. */
    @Volatile private var castGen = 0
    private var autoAdvancing = false
    // Altyazı (videoya göre hatırlanır)
    private val pickSubtitle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onSubtitlePicked(uri)
    }
    private var saveCounter = 0
    @Volatile private var pendingVolume: Float? = null
    private var volumeSendJob: Job? = null
    private val pickMedia = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { playlist = emptyList(); playIndex = -1; playAlbumId = null; castMedia(uri, pendingKind) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Bluetooth kumanda modu yarıda kaldıysa telefonun Bluetooth adı eski haline döner
        BleRemote.restoreNameIfLeft(this)
        // Kenardan kenara: arka plan saat şeridinin ve alttaki çizginin arkasına kadar uzanır (şeritler şeffaf, simgeler açık renk)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        // Telefonda müzik yalnızca uygulama açıkken çalar: arka plana geçince duraklar
        lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) PhonePlayer.pause()
        })
        DiagLog.init(filesDir)
        // TV'ye her zaman Wi-Fi'dan gidilir; Wi-Fi gidip gelince kumanda durumu anında güncellenir
        WifiNet.init(applicationContext)
        WifiNet.onChange = { on -> runOnUiThread { onWifiChange(on) } }
        CrashLog.header = runCatching {
            "TV Kumanda ${packageManager.getPackageInfo(packageName, 0).versionName} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        }.getOrDefault("")
        adb = TvRemote(applicationContext)
        atv = AtvRemote(applicationContext)
        TvTools.adb = adb
        TvTools.isAdb = { method == ConnMethod.ADB }
        TvTools.sendKey = { code -> runOnUiThread { key(code) } }
        TvTools.sendText = { t -> runOnUiThread { sendText(t) } }
        TvTools.atvLink = { url -> atv.openLink(url) }
        TvTools.appIcons = { apps.associate { it.pkg to it.icon } }
        ShareSend.useAdb = {
            val ip = currentIp.ifBlank { prefs.getString("ip", "") ?: "" }
            prefs.edit().putString("method", ConnMethod.ADB.name).apply()
            ShareSend.job?.phase = SendPhase.WAITING
            switchMethod(ConnMethod.ADB)
            if (ip.isNotBlank()) connect(ip)
        }
        ShareSend.start = { startShareSend() }
        ShareSend.openApp = { pkg ->
            scope.launch {
                val r = withContext(io) { runCatching { TvFiles.open(TvPackage(pkg, pkg, false, false, "", "", 0)) } }
                r.exceptionOrNull()?.let { toast(errorText(it)) }
            }
        }
        TvTools.currentIp = { currentIp }
        TvTools.savedTvs = { savedTvs }
        TvTools.isPaired = { ip -> atv.isPaired(ip) }
        TvTools.connectedIp = { if (state == ConnState.CONNECTED) currentIp else "" }
        TvTools.connectTo = { ip, m ->
            runOnUiThread {
                if (m != method) {
                    prefs.edit().putString("method", m.name).apply()
                    switchMethod(m)
                }
                prefs.edit().putString("ip", ip).apply()
                connect(ip)
            }
        }
        TvTools.diagInfo = {
            listOf(
                "Bağlantı türü" to methodLabel() + if (method == ConnMethod.ADB && fastMode) " (hızlı mod)" else "",
                "Durum" to when (state) {
                    ConnState.CONNECTED -> "Bağlı"
                    ConnState.CONNECTING -> "Bağlanıyor"
                    ConnState.ERROR -> "Hata: $message"
                    ConnState.IDLE -> "Bağlı değil"
                },
                "TV" to (savedTvs.firstOrNull { it.ip == currentIp }?.name ?: tvName).ifBlank { "-" },
                "TV adresi" to currentIp.ifBlank { "-" },
                "Kayıtlı TV" to savedTvs.size.toString()
            )
        }
        // TV'de çalan medya: uygulama ekrandayken, Kumanda sekmesi açıkken ve ADB bağlıyken 2 sn'de bir sorulur.
        // Tuş sırasından (io) değil ayrı yoldan gider: TV geç cevap verirse basılan tuş arkada beklemesin.
        scope.launch {
            while (isActive) {
                delay(2000)
                val visible = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                if (state != ConnState.CONNECTED || method != ConnMethod.ADB || !fastMode) { nowPlaying = null; continue }
                if (!visible || !LiveUi.remoteTabOpen) continue      // gösterilmiyorsa sorulmaz; son bilgi kalır
                val np = withContext(Dispatchers.IO) { runCatching { adb.nowPlaying() }.getOrNull() }
                if (np == null || !np.sameAs(nowPlaying)) nowPlaying = np
            }
        }
        // ADB nabzı: uygulama ekrandayken ~10 sn'de bir (hızlı mod yoksa 20 sn) bağlantı canlı mı diye sorulur.
        // Standart'ta gerek yok: TV zaten 5 sn'de bir kendisi soruyor.
        scope.launch {
            while (isActive) {
                delay(if (fastMode) 10_000 else 20_000)
                val visible = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                if (!visible || state != ConnState.CONNECTED || method != ConnMethod.ADB) continue
                if (android.os.SystemClock.elapsedRealtime() - lastSendAt < 5_000) continue
                checkPulse()
            }
        }
        TvTools.onRebooting = { runOnUiThread { reconnectAfterReboot() } }
        VolumeCtl.setTo = { v -> runOnUiThread { setVolumeTo(v) } }
        atv.onVolume = { level, max -> runOnUiThread { volume = level; volumeMax = max; muted = atv.muted() } }
        atv.onDisconnected = { runOnUiThread { onStandardDisconnected() } }
        atv.onImeShow = { value -> runOnUiThread { onTvKeyboard(value) } }
        atv.onImeHide = { runOnUiThread { if (typing) closeTyping() } }
        atv.onFieldState = { present -> runOnUiThread { imeReady = present } }
        mediaServer = MediaServer(applicationContext)
        thumbLib = MediaLibrary.get(applicationContext)
        dlnaClient = DlnaClient(applicationContext)
        repeatMode = runCatching { MusicRepeat.valueOf(getSharedPreferences("ayarlar", Context.MODE_PRIVATE).getString("tekrar", "ALL")!!) }.getOrDefault(MusicRepeat.ALL)
        shuffle = getSharedPreferences("ayarlar", Context.MODE_PRIVATE).getBoolean("karistir", false)
        slideSec = getSharedPreferences("ayarlar", Context.MODE_PRIVATE).getInt("slayt_sn", 5)
        setupMediaSession()
        CastService.controller = { a -> runOnUiThread { onNotificationAction(a) } }
        castClient.onStatus = { st -> runOnUiThread { onCastStatus(st) } }
        castClient.onAppClosed = { runOnUiThread { onCastAppClosed() } }
        castClient.onClosed = { reason -> runOnUiThread { onCastClosed(reason) } }
        castClient.onVolume = { v -> runOnUiThread { castVolumeKnown = v; if (cast.phase != CastPhase.NONE) cast = cast.copy(volume = v) } }
        prefs = getSharedPreferences("ayarlar", Context.MODE_PRIVATE)
        AppSettings.load(this)
        restoreLastCast()
        CastPanel.onOpen = { openCastPanel() }
        CastPanel.onClose = ::closeCastPanel
        CastPanel.onSearch = { searchCc(true); searchDlna(true) }
        CastPanel.onDisconnect = ::disconnectCast
        savedTvs = SavedTv.load(prefs.getString("tvs", null))
        val savedIp = prefs.getString("ip", "") ?: ""
        method = runCatching { ConnMethod.valueOf(prefs.getString("method", null) ?: "ADB") }.getOrDefault(ConnMethod.ADB)

        setContent {
            RemoteTheme {
                RemoteScreen(
                    ui = UiState(state, message, tvName, fastMode, apps, volume, volumeMax, volumeTick, method, pairing, pairingError, savedTvs, micActive,
                        typing, typingSeed, typingSeedTick, imeReady, typingHint, castTabTick, muted),
                    initialIp = savedIp,
                    onConnect = { ip ->
                        prefs.edit().putString("ip", ip).apply()
                        connect(ip)
                    },
                    // Ayar açıksa kumanda tuşlarında kısa titreşim (telefonun ses tuşlarında değil)
                    onKey = { code -> AppSettings.tapIfEnabled(this@MainActivity); key(code) },
                    onText = ::sendText,
                    onMouse = ::mouse,
                    onLaunch = { app -> run { this.launch(app) } },
                    onMethod = { m ->
                        if (m != method) {
                            prefs.edit().putString("method", m.name).apply()
                            switchMethod(m)
                        }
                    },
                    onPairCode = ::submitPairingCode,
                    onPickSaved = ::connectSaved,
                    onMic = ::onMic,
                    onForgetSaved = { tv ->
                        if (state == ConnState.CONNECTED && currentIp == tv.ip) disconnect()
                        savedTvs = savedTvs.filterNot { it.ip == tv.ip }
                        prefs.edit().putString("tvs", SavedTv.save(savedTvs)).apply()
                    },
                    onRenameSaved = { tv, nick ->
                        savedTvs = savedTvs.map { if (it.ip == tv.ip) it.copy(nick = nick.trim()) else it }
                        prefs.edit().putString("tvs", SavedTv.save(savedTvs)).apply()
                        if (currentIp == tv.ip) savedTvs.firstOrNull { it.ip == tv.ip }?.let { tvName = it.display }
                    },
                    onDisconnect = ::disconnect,
                    onSeekTv = { ms -> scope.launch(io) { runCatching { adb.seekTo(ms) } }; nowPlaying = nowPlaying?.copy(positionMs = ms, at = android.os.SystemClock.elapsedRealtime()) },
                    onWake = { tv -> scope.launch(io) { val ok = runCatching { WakeOnLan.send(tv.mac, tv.ip) }.isSuccess; runOnUiThread { toast(if (ok) "Uyandırma sinyali gönderildi; TV açılınca bağlanabilirsin" else "Uyandırma sinyali gönderilemedi") } } },
                    onPairCancel = ::cancelPairing,
                    onOpenTyping = { openTyping(atv.imeText) },
                    onCloseTyping = ::closeTyping,
                    onLiveText = ::onLiveText,
                    onTypingSubmit = ::submitTyping,
                    onTvSearch = { run { this.key(RemoteMsg.KEYCODE_SEARCH) } },
                    onRunShortcut = ::runShortcut,
                    cast = cast,
                    onCastPick = ::pickForCast,
                    onCastItem = { item, list, albumId, startAt ->
                        val go = { playAlbumId = albumId; playFromList(list, list.indexOf(item), startAt = startAt) }
                        // Bağlı değilken dokunulan öğe: panel açılır, cihaz seçilince bu öğe oynar
                        if (castTargetReady()) go() else openCastPanel(item.title, go)
                    },
                    onCastPrev = { castStep(-1) },
                    onCastNext = { castStep(1) },
                    onCastSkip = ::castSkip,
                    onCastWarmup = ::castWarmup,
                    onCastUrl = ::playUrl,
                    onCastVolume = ::castVolume,
                    onCastPlayAt = { i -> castStepTick++; playFromList(playlist, i) },
                    onCastRepeat = ::cycleRepeat,
                    onCastShuffle = ::toggleShuffle,
                    onCastSlideshow = ::toggleSlideshow,
                    onCastSlideSec = ::cycleSlideSec,
                    onCastSubtitle = ::subtitleAction,
                    dlna = dlnaUi,
                    onCastRoute = { r -> selectedRoute = r },
                    onDlnaPick = ::pickDlna,
                    onDlnaSearch = { searchDlna(force = true) },
                    cc = ccUi.copy(
                        tvName = if (state == ConnState.CONNECTED) tvName else "",
                        tvIp = if (state == ConnState.CONNECTED) currentIp else ""
                    ),
                    onCcPick = ::pickCc,
                    onCcSearch = { searchCc(force = true) },
                    onCastToggle = ::castToggle,
                    onCastSeek = ::castSeek,
                    onCastStop = ::castStop
                )
            }
        }

        if (savedIp.isNotBlank() && AppSettings.autoConnect) connect(savedIp)
        ShareShortcuts.publish(this)
        handleShare(intent)
        // Oynatıcı durumu değiştikçe bildirim ve kilit ekranı güncellenir
        scope.launch { androidx.compose.runtime.snapshotFlow { cast }.collect { syncMediaSession(it) } }
    }

    private fun connect(ip: String) {
        if (ip.isBlank()) { state = ConnState.ERROR; message = "IP adresi gir"; return }
        val gen = ++connGen
        lostByNetwork = false
        currentIp = ip
        state = ConnState.CONNECTING
        message = if (method == ConnMethod.ADB) "Bağlanıyor… TV'de izin isterse onayla" else "Bağlanıyor…"
        val link = remote
        if (link === adb) adb.dropLink()   // ölü hatta takılmış bir iş varsa yeni bağlantıyı bekletmesin
        DiagLog.log("Bağlanılıyor: $ip (${methodLabel()})")
        scope.launch {
            try {
                val model = withContext(io) { link.connectTo(ip) }
                if (gen != connGen) { closeIfStale(link); return@launch }
                onConnected(model, ip)
            } catch (e: AtvRemote.PairingRequired) {
                if (gen != connGen) return@launch
                DiagLog.log("Eşleştirme gerekli: $ip")
                startPairing(ip)
            } catch (e: Exception) {
                if (gen != connGen) return@launch
                state = ConnState.ERROR
                if (e is TvSocket.NoWifi) lostByNetwork = true
                message = "Bağlanamadı: ${connError(e)}"
                DiagLog.log("Bağlanamadı: $ip (${methodLabel()}) — ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }
    }

    private fun onConnected(model: String, ip: String) {
        // Başarılı her bağlantı kayıtlı TV listesinin en başına yazılır
        val old = savedTvs.firstOrNull { it.ip == ip }
        // Model adı ADB'den daha temiz geliyor; Standart bağlantı eski adı ezmez
        val name = if (old != null && method == ConnMethod.STANDARD) old.name else model.ifBlank { old?.name ?: ip }
        val saved = SavedTv(ip, name, method, old?.nick ?: "", old?.mac ?: "")
        savedTvs = listOf(saved) + savedTvs.filterNot { it.ip == ip }
        prefs.edit().putString("tvs", SavedTv.save(savedTvs)).apply()
        tvName = saved.display
        if (method == ConnMethod.ADB && saved.mac.isBlank()) learnMac(ip)
        // TV yeniden başladıysa nöbetçi durmuştur; açık bir ayar varsa yeniden başlatılır
        if (method == ConnMethod.ADB) scope.launch(Dispatchers.IO) {
            // "Ses sınırı" aracı kaldırıldı (v0.149): eskiden açılmış bir sınır kapatılamaz hâlde kalmasın
            runCatching {
                if (TvWatcher.read().config.volMax >= 0) { TvWatcher.update { it.copy(volMax = -1) }; DiagLog.log("Eski ses sınırı kapatıldı") }
            }
            runCatching { TvWatcher.ensureRunning() }.onFailure { DiagLog.log("Nöbetçi başlatılamadı: ${it.message.orEmpty()}") }
        }
        fastMode = remote.isFast
        state = ConnState.CONNECTED
        message = ip
        DiagLog.log("Bağlandı: ${model.ifBlank { "?" }} ($ip, ${methodLabel()}${if (method == ConnMethod.ADB) ", hızlı mod: ${if (fastMode) "açık" else "kapalı"}" else ""})")
        apps = emptyList()
        loadApps(ip)
        refreshVolume(0)
        pendingLink?.let { url -> pendingLink = null; openSharedLink(url) }
        startShareSend()
    }

    /** Yeniden başlatılan TV açılana kadar bekler, sonra kendiliğinden yeniden bağlanır (en fazla ~3 dk). */
    private fun reconnectAfterReboot() {
        val ip = currentIp
        val link = remote
        val gen = ++connGen
        if (link === adb) adb.dropLink()   // TV kapandı; cevap bekleyen işler boşuna takılmasın
        state = ConnState.CONNECTING
        message = "TV yeniden başlıyor…"
        DiagLog.log("TV yeniden başlatıldı, açılması bekleniyor: $ip")
        scope.launch {
            delay(25_000)
            repeat(32) {
                if (gen != connGen) return@launch
                try {
                    val model = withContext(io) { link.connectTo(ip) }
                    if (gen != connGen) { closeIfStale(link); return@launch }
                    onConnected(model, ip)
                    return@launch
                } catch (_: Exception) {
                    delay(5_000)
                }
            }
            if (gen != connGen) return@launch
            state = ConnState.ERROR
            message = "TV yeniden başladıktan sonra bağlanamadı"
            DiagLog.log("TV yeniden başladıktan sonra bağlanamadı: $ip")
        }
    }

    /** Kayıtlı bir TV'ye, en son çalışan yöntemiyle bağlanır. */
    private fun connectSaved(tv: SavedTv) {
        if (tv.method != method) {
            prefs.edit().putString("method", tv.method.name).apply()
            switchMethod(tv.method)   // diğer yöntemin bağlantısını kapatır
        }
        // Aynı yöntemde eski bağlantıyı connectTo() kendisi, aynı iş parçacığında kapatır
        prefs.edit().putString("ip", tv.ip).apply()
        connect(tv.ip)
    }

    /** Bağlantıyı kapatır (kayıt durur). */
    private fun disconnect() {
        val old = remote
        connGen++
        lostByNetwork = false
        pairing = false
        closeTyping()
        closeLink(old)
        if (state == ConnState.CONNECTED) DiagLog.log("Bağlantı kullanıcı tarafından kapatıldı")
        state = ConnState.IDLE
        fastMode = false
        apps = emptyList()
        volume = null
        muted = null
        message = "Bağlı değil"
    }

    /** TV'nin ağ kartının adresini (MAC) öğrenip kaydeder; Wi-Fi ile uyandırmak için gerekir. */
    private fun learnMac(ip: String) {
        scope.launch(io) {
            val mac = runCatching {
                val out = adb.shell("for i in \$(ls /sys/class/net); do a=\$(ip -4 -o addr show \$i 2>/dev/null | grep -c '$ip/'); [ \"\$a\" != 0 ] && cat /sys/class/net/\$i/address; done")
                out.lines().map { it.trim() }.firstOrNull { Regex("([0-9a-f]{2}:){5}[0-9a-f]{2}").matches(it) }
            }.getOrNull() ?: return@launch
            runOnUiThread {
                savedTvs = savedTvs.map { if (it.ip == ip) it.copy(mac = mac) else it }
                prefs.edit().putString("tvs", SavedTv.save(savedTvs)).apply()
            }
        }
    }

    /** Yöntem değişince açık bağlantı kapatılır; diğer yönteme otomatik geçiş yapılmaz. */
    private fun switchMethod(m: ConnMethod) {
        val old = remote
        connGen++
        lostByNetwork = false
        method = m
        DiagLog.log("Bağlantı türü değişti: ${methodLabel()}")
        pairing = false
        closeTyping()
        closeLink(old)
        state = ConnState.IDLE
        fastMode = false
        apps = emptyList()
        volume = null
        muted = null
        message = "Bağlı değil"
    }

    // ---------- Standart bağlantı: eşleştirme ----------

    private fun startPairing(ip: String) {
        val gen = connGen   // bu arada kesilir ya da başka TV'ye geçilirse kod penceresi açılmaz
        state = ConnState.CONNECTING
        message = "Eşleştirme başlatılıyor… TV'de kod görünecek"
        scope.launch {
            try {
                withContext(io) { atv.startPairing(ip) }
                if (gen != connGen) return@launch
                pairingError = ""
                pairing = true
                message = "TV ekranındaki kodu gir"
            } catch (e: Exception) {
                if (gen != connGen) return@launch
                state = ConnState.ERROR
                message = "Eşleştirme başlatılamadı: ${e.message ?: e.javaClass.simpleName}"
                DiagLog.log("Eşleştirme başlatılamadı: $ip — ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }
    }

    private fun submitPairingCode(code: String) {
        val gen = connGen
        val ip = currentIp
        scope.launch {
            try {
                withContext(io) { atv.finishPairing(code) }
                if (gen != connGen) return@launch
                pairing = false
                message = "Eşleşti, bağlanıyor…"
                DiagLog.log("Eşleşti: $ip")
                val model = withContext(io) { atv.connectTo(ip) }
                if (gen != connGen) { closeIfStale(atv); return@launch }
                onConnected(model, ip)
            } catch (e: AtvRemote.BadCode) {
                if (gen != connGen) return@launch
                pairingError = e.message ?: "Kod hatalı"   // pencere açık kalır, yeniden denenebilir
                DiagLog.log("Eşleştirme kodu kabul edilmedi")
            } catch (e: Exception) {
                if (gen != connGen) return@launch
                pairing = false
                state = ConnState.ERROR
                message = "Eşleştirilemedi: ${e.message ?: e.javaClass.simpleName}"
                DiagLog.log("Eşleştirilemedi: $ip — ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }
    }

    private fun cancelPairing() {
        connGen++
        pairing = false
        scope.launch(io) { atv.cancelPairing() }
        state = ConnState.IDLE
        message = "Eşleştirme iptal edildi"
    }

    /** TV bağlantıyı kapattıysa (ör. uyku sonrası) bir kez sessizce yeniden bağlanmayı dener. */
    private fun onStandardDisconnected() {
        if (method != ConnMethod.STANDARD || state != ConnState.CONNECTED) return
        onLinkLost("Standart bağlantıyı TV kapattı")
    }

    /**
     * Bağlantı koptu (TV kapattı ya da nabız cevapsız kaldı): ekranda "Bağlı" kalmaz, bir kez sessizce
     * yeniden bağlanılır. Olmazsa hata gösterilir; Wi-Fi geri gelince ya da uygulama öne gelince yeniden denenir.
     */
    private fun onLinkLost(why: String) {
        val ip = currentIp
        if (!WifiNet.available && TvSocket.isLocal(ip)) { onWifiChange(false); return }
        val link = remote
        val gen = ++connGen
        // Takılmış tuş/komut kilitleri bırakılır; yoksa connectTo() onları sonsuza kadar bekler
        if (link === adb) adb.dropLink()
        DiagLog.log("$why, yeniden bağlanılıyor: $ip")
        state = ConnState.CONNECTING
        message = "Bağlantı koptu, yeniden bağlanılıyor…"
        fastMode = false
        scope.launch {
            delay(1000)
            try {
                val model = withContext(io) { link.connectTo(ip) }
                if (gen != connGen) { closeIfStale(link); return@launch }
                onConnected(model, ip)
                DiagLog.log("Yeniden bağlandı: $ip")
            } catch (e: Exception) {
                if (gen != connGen) return@launch
                state = ConnState.ERROR
                lostByNetwork = true
                message = "Bağlantı koptu: ${connError(e)}"
                DiagLog.log("Bağlantı koptu: $ip — ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }
    }

    /** ADB nabzı: cevap gelmezse bağlantı kopmuş sayılır. */
    private fun checkPulse() {
        if (pulseRunning) return
        pulseRunning = true
        // Dosya aktarımı hattı doldurur, TV nabza geç cevap verir: bu arada sabırlı sorulur. TV uzun süre hiç ses vermezse
        // hat kesilir; aktarımın kendisi bağlantıyı toparlayıp bir kez baştan dener (burada yeniden bağlanılmaz, ikisi çakışır)
        if (TvFiles.transferring) {
            scope.launch {
                val alive = withContext(Dispatchers.IO) { runCatching { adb.aliveDuringTransfer() }.getOrDefault(true) }
                pulseRunning = false
                if (alive || !TvFiles.transferring || state != ConnState.CONNECTED || method != ConnMethod.ADB) return@launch
                DiagLog.log("Aktarım sırasında TV cevap vermiyor, bağlantı kesiliyor")
                adb.dropLink(willReconnect = false)
                TvFiles.dropFastSocket()
            }
            return
        }
        val gen = connGen
        scope.launch {
            // Tek cevapsızlık kopma sayılmaz (uygulamaya dönüşte Wi-Fi bir an geç uyanabiliyor): 2 sn sonra bir daha sorulur
            val ok = withContext(Dispatchers.IO) {
                if (runCatching { adb.ping() }.getOrDefault(false) || TvFiles.transferring) true
                else { Thread.sleep(2000); runCatching { adb.ping(timeoutSec = 3, shellOnly = true) }.getOrDefault(false) }
            }
            pulseRunning = false
            if (ok || TvFiles.transferring || gen != connGen || state != ConnState.CONNECTED || method != ConnMethod.ADB) return@launch
            onLinkLost("ADB nabzı cevapsız")
        }
    }

    /** Wi-Fi gitti: bağlantı hemen kapatılır (mobil veride "Bağlı" görünmez). Geldi: kopan bağlantı yeniden kurulur. */
    private fun onWifiChange(on: Boolean) {
        if (!on) {
            if (state != ConnState.CONNECTED && state != ConnState.CONNECTING) return
            if (!TvSocket.isLocal(currentIp)) return       // uzaktan (VPN) bağlantıya dokunulmaz
            val old = remote
            connGen++
            pairing = false
            closeTyping()
            closeLink(old)
            state = ConnState.ERROR
            fastMode = false
            apps = emptyList()
            volume = null
            muted = null
            lostByNetwork = true
            message = "Wi-Fi bağlantısı gitti; geri gelince yeniden bağlanılacak"
            DiagLog.log("Wi-Fi gitti, TV bağlantısı kapatıldı")
        } else {
            if (!lostByNetwork || currentIp.isBlank()) return
            if (state == ConnState.CONNECTED || state == ConnState.CONNECTING) return
            scope.launch {
                delay(1500)   // Wi-Fi'ın adres alması için kısa bekleme
                if (!lostByNetwork || state == ConnState.CONNECTED || state == ConnState.CONNECTING || !WifiNet.available) return@launch
                DiagLog.log("Wi-Fi geri geldi, yeniden bağlanılıyor: $currentIp")
                connect(currentIp)
            }
        }
    }

    /** Eski bir denemenin geç gelen başarısı: o bağlantı artık kullanılmıyorsa kapatılır. */
    private fun closeIfStale(link: RemoteLink) {
        if (remote !== link || (state != ConnState.CONNECTING && state != ConnState.CONNECTED))
            closeLink(link)
    }

    /**
     * Bağlantıyı, bağlanma işleriyle aynı sırada kapatır. Ayrı bir iş parçacığında gecikince, hemen ardından kurulan
     * yeni bağlantıyı kapatabiliyordu ("Kes" ve hemen "Bağlan", TV ya da bağlantı türü değiştirme).
     */
    private fun closeLink(link: RemoteLink) {
        if (link === adb) adb.dropLink()
        scope.launch(io) { runCatching { link.close() } }
    }

    /** Bağlantı hatasını sade cümleye çevirir. */
    private fun connError(e: Exception): String = when (e) {
        is TvSocket.NoWifi -> e.message.orEmpty()
        is java.net.SocketTimeoutException -> "TV yanıt vermedi (kapalı ya da başka ağda olabilir)"
        is java.net.NoRouteToHostException -> "TV'ye ulaşılamadı (kapalı ya da IP değişmiş olabilir)"
        is java.net.ConnectException ->
            if (e.message.orEmpty().contains("refused", ignoreCase = true)) "TV bağlantıyı kabul etmedi (bu bağlantı türü TV'de kapalı olabilir)"
            else "TV'ye ulaşılamadı (kapalı ya da IP değişmiş olabilir)"
        else -> e.message ?: e.javaClass.simpleName
    }

    override fun onResume() {
        super.onResume()
        // Uygulama öne gelince: ADB bağlıysa hemen nabız; ağ yüzünden koptuysa yeniden bağlan
        if (state == ConnState.CONNECTED && method == ConnMethod.ADB) checkPulse()
        else if (lostByNetwork && state == ConnState.ERROR && currentIp.isNotBlank() &&
            (WifiNet.available || !TvSocket.isLocal(currentIp))) connect(currentIp)
    }

    private fun loadApps(ip: String) {
        val link = remote
        scope.launch {
            // Bu TV'nin son listesi önbellekten anında gösterilir, güncel liste arkadan gelir
            if (link === adb) {
                val cached = withContext(Dispatchers.IO) { adb.cachedApps(ip) }
                if (cached.isNotEmpty() && apps.isEmpty() && remote === link) apps = cached
            }
            val fresh = withContext(Dispatchers.IO) { runCatching { link.listApps() }.getOrDefault(emptyList()) }
            // Simgesiz yedek liste (hızlı mod açılamadıysa) simgeli önbelleğin yerine geçmez
            val downgrade = fresh.none { it.icon != null } && apps.any { it.icon != null }
            if (remote === link && !downgrade && (fresh.isNotEmpty() || apps.isEmpty())) apps = fresh
        }
    }

    /** Ses değişince kısa bir bekleme sonrası TV'den gerçek ses seviyesini okur. */
    private fun refreshVolume(delayMs: Long = 350) {
        volumeJob?.cancel()
        volumeJob = scope.launch {
            delay(delayMs)
            val link = remote
            val v = withContext(Dispatchers.IO) { runCatching { link.volume() }.getOrNull() }
            if (v != null) { volume = v.first; volumeMax = v.second }
            // Standart'ta TV'nin bildirdiği kesin; ADB'de yalnızca "sessiz" doğrulaması alınır
            // (Philips "sessiz değil" diyebiliyor), tuşa basınca yapılan değişiklik bozulmaz.
            val m = withContext(Dispatchers.IO) { runCatching { link.muted() }.getOrNull() }
            if (link === atv) { if (m != null) muted = m } else if (m == true) muted = true
        }
    }

    /** Bağlantı üzerinde arka planda iş çalıştırır. */
    private fun run(action: RemoteLink.() -> Unit) {
        if (state != ConnState.CONNECTED) { message = "Önce TV'ye bağlan"; return }
        val link = remote
        scope.launch {
            try {
                withContext(io) { link.action() }
                lastSendAt = android.os.SystemClock.elapsedRealtime()
                fastMode = remote.isFast
            } catch (e: Exception) {
                if (remote !== link || state != ConnState.CONNECTED) return@launch   // bu arada başka bağlantı kuruldu
                connGen++
                state = ConnState.ERROR
                lostByNetwork = true
                fastMode = false
                message = "Bağlantı koptu: ${e.message ?: e.javaClass.simpleName}"
                DiagLog.log("Bağlantı koptu (${methodLabel()}): ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }
    }

    private fun key(code: Int) {
        run { this.key(code) }
        if (code == Keys.VOL_UP || code == Keys.VOL_DOWN || code == Keys.MUTE) {
            // Anında göster (tahmini), ardından TV'den gerçek değeri oku
            volume?.let { v ->
                volume = when (code) {
                    Keys.VOL_UP -> (v + 1).coerceAtMost(volumeMax)
                    Keys.VOL_DOWN -> (v - 1).coerceAtLeast(0)
                    else -> v
                }
            }
            // Sessiz tuşu anında yanar/söner; ses tuşları TV'nin sessizini kaldırır
            muted = if (code == Keys.MUTE) muted != true else false
            volumeTick++
            refreshVolume()
        }
    }

    private var volumeSetJob: Job? = null

    /**
     * Ses çubuğu: sesi [target] seviyesine getirir. ADB'de doğrudan ayarlanır; Standart'ta (ya da TV doğrudan
     * ayarı kabul etmezse) aradaki fark kadar ses tuşuna basılır. Yeni sürükleme öncekini iptal eder.
     */
    private fun setVolumeTo(target: Int) {
        if (state != ConnState.CONNECTED) return
        val start = volume ?: return
        val goal = target.coerceIn(0, volumeMax)
        if (goal == start) return
        volume = goal
        volumeTick++
        volumeSetJob?.cancel()
        val link = remote
        val isAdb = method == ConnMethod.ADB
        volumeSetJob = scope.launch {
            try {
                withContext(io) {
                    val direct = isAdb && runCatching { adb.setVolume(goal) }.getOrDefault(false)
                    if (!direct) {
                        // Güncel değerden başla: önceki sürükleme yarıda kesilmiş olabilir
                        val now = runCatching { link.volume()?.first }.getOrNull() ?: start
                        val steps = goal - now
                        val code = if (steps > 0) Keys.VOL_UP else Keys.VOL_DOWN
                        repeat(kotlin.math.abs(steps)) {
                            if (!isActive) return@withContext
                            link.key(code)
                            Thread.sleep(if (isAdb) 40 else 70)
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                DiagLog.log("Ses ayarlanamadı: ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
            refreshVolume(500)
        }
    }

    // ---------- Kısayollar ----------

    private var shortcutJob: Job? = null

    /** TV işleri bu sınıftaki mevcut bağlantıyla yapılır; adımlar arka planda sırayla çalışır, bitince [done] ana iş parçacığında çağrılır. */
    private fun runShortcut(steps: List<Step>, done: (String?) -> Unit) {
        if (shortcutJob?.isActive == true) { done("Başka bir kısayol çalışıyor"); return }
        val link = remote
        val ip = currentIp
        val adbMethod = method == ConnMethod.ADB
        val host = object : ShortcutHost {
            override fun key(code: Int) { link.key(code) }
            override fun launch(pkg: String, activity: String, name: String) { link.launch(TvApp(pkg, activity, name)) }
            override fun text(value: String) { link.text(value) }
            override fun wake() {
                val tv = savedTvs.firstOrNull { it.ip == ip }
                val mac = tv?.mac.orEmpty()
                if (ip.isBlank() || mac.isBlank()) error("TV'nin MAC adresi bilinmiyor (ADB ile bir kez bağlanınca öğrenilir)")
                WakeOnLan.send(mac, ip)
            }
            override fun setVolume(level: Int) {
                val direct = adbMethod && runCatching { adb.setVolume(level) }.getOrDefault(false)
                if (direct) return
                val range = link.volume() ?: error("TV'nin ses seviyesi okunamadı")
                val goal = level.coerceIn(0, range.second)
                val steps = goal - range.first
                val code = if (steps > 0) Keys.VOL_UP else Keys.VOL_DOWN
                repeat(kotlin.math.abs(steps)) { link.key(code); Thread.sleep(if (adbMethod) 40 else 70) }
            }
            override fun sleepAfter(minutes: Int) {
                val at = System.currentTimeMillis() + minutes * 60_000L
                if (adbMethod) TvWatcher.update { it.copy(sleepAt = at, fade = true) }
                else PhoneTimers.scheduleSleep(this@MainActivity, ip, at)
            }
        }
        shortcutJob = scope.launch(Dispatchers.IO) {
            val result = ShortcutRunner.run(steps, host)
            withContext(Dispatchers.Main) {
                done(when (result) {
                    RunResult.Done -> null
                    is RunResult.Failed -> "${result.index + 1}. adım (${result.step.label}): ${result.reason}"
                })
                if (state == ConnState.CONNECTED) refreshVolume()
            }
        }
    }

    private fun mouse(line: String) {
        if (state != ConnState.CONNECTED) return
        val link = remote
        // Tuş sırasına (io) girmez: TvRemote.mouse beklemeden kendi fare sırasına koyar (MouseQueue)
        runCatching { link.mouse(line) }
    }

    private fun sendText(value: String) {
        if (value.isEmpty()) return
        run { this.text(value) }
    }

    // ---------- Yazma ekranı (Standart) ----------

    /** TV'de yazı kutusu açıldı: ekran kapalıysa kutudaki metinle açılır. */
    private fun onTvKeyboard(value: String) {
        if (method != ConnMethod.STANDARD || state != ConnState.CONNECTED) return
        typingHint = atv.imeHint
        // Yalnızca gerçek kutu seçiminde çağrılır (kutu bilgisi içeren mesaj)
        if (!typing && System.currentTimeMillis() - typingClosedAt > 2000) openTyping(value)
    }

    private fun openTyping(seed: String) {
        if (state != ConnState.CONNECTED) { message = "Önce TV'ye bağlan"; return }
        typingSeed = seed
        typingHint = atv.imeHint
        typingSeedTick++
        liveText = seed
        atv.startTyping(seed)
        // TV'de yazı kutusu seçili mi: ekrandaki bilgi satırı buna göre gösterilir
        // (sonraki değişiklikler onFieldState ile gelir)
        imeReady = atv.hasTextField
        typing = true
    }

    private var typingClosedAt = 0L

    private fun closeTyping() {
        if (typing) typingClosedAt = System.currentTimeMillis()
        typing = false
    }

    /** Canlı yazma: her değişiklik TV'ye gider (TV tarafında sırayla, cevap beklenerek uygulanır). */
    private fun onLiveText(value: String) {
        liveText = value
        if (state == ConnState.CONNECTED) atv.type(value)
    }

    /** Telefon klavyesindeki Ara/Git: son metni uygular, TV'ye Enter basar, ekranı kapatır. */
    private fun submitTyping() {
        atv.typeAndEnter(liveText)
        closeTyping()
    }

    // ---------- Cast ----------

    private fun pickForCast(kind: MediaKind) {
        if (!castTargetReady()) { openCastPanel { pickForCast(kind) }; return }
        pendingKind = kind
        runCatching { pickMedia.launch(kind.mimeFilter) }.onFailure { toast("Dosya seçici açılamadı") }
    }

    private fun isWebUri(uri: android.net.Uri) = uri.scheme.equals("http", true) || uri.scheme.equals("https", true)

    /** TV'nin medyayı çekeceği adres: internet adresi olduğu gibi, telefondaki dosya yerel sunucudan. */
    private fun castSource(uri: android.net.Uri, mime: String, ip: String): String =
        if (isWebUri(uri)) uri.toString() else mediaServer.publish(uri, mime, ip)

    /** "URL'den oynat" ve paylaşılan doğrudan video linkleri: adres TV'ye verilir, TV kendisi çeker. */
    private fun playUrl(raw: String) {
        val url = CastUrl.parse(raw)
        if (url == null) { toast("Geçerli bir adres değil"); return }
        val title = CastUrl.title(url)
        if (!castTargetReady()) { openCastPanel(title) { playUrl(url) }; return }
        AppSettings.addCastUrl(this, url)
        scope.launch {
            // Uzantı yoksa ne olduğu sunucuya sorulur; cevap gelmezse yine de denenir
            var mime = CastUrl.mimeOf(url)
            if (mime == null) {
                val type = withContext(kotlinx.coroutines.Dispatchers.IO) { probeContentType(url) }
                if (CastUrl.isPageType(type)) {
                    toast("Bu adres bir internet sayfası, video değil. Videonun doğrudan adresi gerekiyor.")
                    return@launch
                }
                mime = type?.takeIf { CastUrl.isMediaType(it) }?.substringBefore(';')?.trim()
            }
            playlist = emptyList(); playIndex = -1; playAlbumId = null
            val finalMime = mime ?: "video/mp4"
            castMedia(android.net.Uri.parse(url), CastUrl.kindOf(finalMime), title, finalMime)
        }
    }

    private fun probeContentType(url: String): String? = runCatching {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            c.requestMethod = "HEAD"
            c.connectTimeout = 4000
            c.readTimeout = 4000
            if (c.responseCode in 200..299) c.contentType else null
        } finally { c.disconnect() }
    }.getOrNull()

    /** Seçilen dosyayı telefondaki sunucudan yayınlar ve TV'nin Chromecast'ine oynatır. */
    private fun castMedia(
        uri: android.net.Uri, kind: MediaKind, knownTitle: String? = null, knownMime: String? = null,
        startAt: Double = 0.0, askResume: Boolean = true, route: CastRoute = nextRoute()
    ) {
        val dev = dlnaUi.selected
        if (route == CastRoute.CHROMECAST && ccTargetIp().isBlank()) { toast(ccMissingText()); return }
        if (route == CastRoute.DLNA && dev == null) { toast("Önce bir DLNA cihazı seç"); return }
        // Başka yoldan yayın sürüyorsa o durdurulur (aynı anda iki cihaza yayın yapılmaz)
        if (cast.phase != CastPhase.NONE && cast.route != route) stopRouteQuietly(cast.route)
        // Önceki videonun konumu kaydedilir
        saveResumePosition()
        val auto = autoAdvancing
        autoAdvancing = false
        // TV'nin büyük ihtimalle açamayacağı biçim: önce uyar (otomatik geçişte sormadan dener)
        val skipCheck = skipFormatCheck
        skipFormatCheck = false
        // Telefondaki TS dosyası Chromecast'e parçalanarak gider; uyarı yerine içeriğine bakılır
        val localTs = route == CastRoute.CHROMECAST && !isWebUri(uri) && kind == MediaKind.VIDEO &&
            TsHls.isTs(knownTitle ?: displayName(uri), knownMime ?: contentResolver.getType(uri))
        // DLNA cihazları genelde bu biçimleri de oynatır; uyarı yalnızca Chromecast'te
        if (route == CastRoute.CHROMECAST && !localTs && askResume && !auto && !skipCheck && likelyUnsupported(knownMime, knownTitle ?: displayName(uri))) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Bu dosya TV'de açılmayabilir")
                .setMessage("TV'nin Chromecast oynatıcısı bu biçimi (MKV, AVI, WMV gibi) genellikle desteklemez.")
                .setPositiveButton("Yine de dene") { _, _ -> continueCast(uri, kind, knownTitle, knownMime, route) }
                .setNegativeButton("Vazgeç", null)
                .show()
            return
        }
        // Daha önce yarıda bırakılmış video: kaldığı yerden devam edilsin mi?
        if (kind == MediaKind.VIDEO && askResume && !auto) {
            val saved = prefs.getFloat(resumeKey(uri), 0f).toDouble()
            if (saved > 0) {
                android.app.AlertDialog.Builder(this)
                    .setTitle(knownTitle ?: kind.label)
                    .setMessage("Bu videoyu daha önce yarıda bırakmıştın.")
                    .setPositiveButton("Kaldığın yerden devam et (${formatTime(saved)})") { _, _ ->
                        castMedia(uri, kind, knownTitle, knownMime, startAt = saved, askResume = false, route = route)
                    }
                    .setNegativeButton("Baştan başla") { _, _ ->
                        prefs.edit().remove(resumeKey(uri)).apply()
                        castMedia(uri, kind, knownTitle, knownMime, startAt = 0.0, askResume = false, route = route)
                    }
                    .show()
                return
            }
        }
        currentUri = uri
        currentMime = knownMime
        val gen = ++castGen
        fun stillWanted() { if (gen != castGen) throw kotlin.coroutines.cancellation.CancellationException("yayın değişti") }
        // TV'de müzik başlıyorsa telefonda çalan müzik susar (iki yerden aynı anda çalmasın)
        if (kind == MediaKind.MUSIC) PhonePlayer.stop()
        askNotificationPermissionOnce()
        val ccOther = ccOther()
        val ip = if (route == CastRoute.DLNA) dev!!.ip else ccTargetIp()
        val title = knownTitle?.ifBlank { null } ?: displayName(uri) ?: kind.label
        val mime = knownMime?.ifBlank { null } ?: contentResolver.getType(uri) ?: kind.fallbackMime
        val subUri = if (kind == MediaKind.VIDEO && route == CastRoute.CHROMECAST) prefs.getString(subtitleKey(uri), null)?.let { android.net.Uri.parse(it) } else null
        cast = CastUi(
            CastPhase.PREPARING, title, kind, hasList = playlist.size > 1,
            currentId = playlist.getOrNull(playIndex)?.takeIf { it.uri == uri }?.id,
            albumId = if (playlist.isNotEmpty()) playAlbumId else null,
            stepTick = castStepTick,
            item = playlist.getOrNull(playIndex)?.takeIf { it.uri == uri },
            volume = castVolumeKnown,
            list = playlist,
            repeat = repeatMode,
            shuffle = shuffle,
            slideshow = slideshow && kind == MediaKind.PHOTO,
            slideSec = slideSec,
            hasSubtitle = subUri != null,
            route = route,
            routeName = if (route == CastRoute.DLNA) dev?.name.orEmpty() else ccOther?.name ?: tvName
        )
        castPollJob?.cancel()
        if (kind != MediaKind.PHOTO) { slideshow = false; slideJob?.cancel() } else if (slideshow) restartSlideTimer()
        scope.launch {
            try {
                if (route == CastRoute.DLNA) {
                    withContext(castIo) {
                        stillWanted()
                        val url = castSource(uri, mime, ip)
                        // Bağlı olduğumuz TV ise ve uykudaysa önce uyandırılır
                        if (dev!!.ip == currentIp && state == ConnState.CONNECTED) wakeTvIfAsleep(ip, waitForCast = false)
                        castStage("DLNA cihazına gönderiliyor…")
                        dlnaSawPlaying = false
                        dlnaClient.load(dev, url, mime, title, kind)
                        if (startAt > 0) runCatching { Thread.sleep(800); dlnaClient.seek(dev, startAt) }
                        dlnaClient.volume(dev)?.let { v -> runOnUiThread { castVolumeKnown = v; cast = cast.copy(volume = v) } }
                    }
                    if (gen != castGen) return@launch
                    if (kind == MediaKind.PHOTO) cast = cast.copy(phase = CastPhase.PLAYING)
                    startCastPolling()
                    return@launch
                }
                withContext(castIo) {
                    stillWanted()
                    val url = if (localTs) {
                        castStage("Video hazırlanıyor…")
                        var shown = -1
                        mediaServer.publishTs(uri, ip) { percent ->
                            stillWanted()   // uzun tarama "durdur"u bekletmesin
                            val step = percent / 10 * 10
                            if (step != shown) { shown = step; castStage("Video hazırlanıyor… %$step") }
                        }
                    } else castSource(uri, mime, ip)
                    // Altyazı: SRT → WebVTT, telefondaki sunucudan
                    val subUrl = subUri?.let { su ->
                        runCatching {
                            val raw = contentResolver.openInputStream(su)!!.use { it.readAtMost(5_000_000) }
                            mediaServer.publishBytes(Subtitles.convert(raw), "text/vtt; charset=utf-8", ip)
                        }.getOrElse { runOnUiThread { toast("Altyazı dosyası okunamadı") }; null }
                    }
                    // Cast cihazı kumandanın bağlı olduğu TV ise ve uykudaysa önce uyandırılır (başka cihaz kumandayla uyandırılamaz)
                    if (state == ConnState.CONNECTED && ip == currentIp) wakeTvIfAsleep(ip)
                    if (!castClient.isConnected || castClient.connectedIp != ip)
                        castStage(if (ccOther == null) "TV'ye bağlanılıyor…" else "${ccOther.name} cihazına bağlanılıyor…")
                    stillWanted()
                    castClient.connect(ip)
                    if (!castClient.hasReceiver) {
                        castStage("TV'de oynatıcı açılıyor…")
                        castClient.prepareReceiver()
                    }
                    stillWanted()
                    castStage("Dosya yükleniyor…")
                    castClient.load(url, if (localTs) TsHls.MIME else mime, title, startAt, subUrl)
                }
                if (gen != castGen) return@launch
                startCastPolling()
            } catch (e: Exception) {
                if (gen != castGen) return@launch
                val webFailed = isWebUri(uri) && e.message.orEmpty().contains("açamadı")
                cast = cast.copy(
                    phase = CastPhase.ERROR,
                    error = when {
                        webFailed -> "TV bu adresi açamadı (video adresi değil, izin gerekiyor ya da biçim desteklenmiyor)"
                        localTs && e !is TsUnsupportedException && e.message.orEmpty().contains("açamadı") ->
                            "TV bu TS videosunu açamadı. DLNA Sunucu ile TV'nin kendi oynatıcısında açabilirsin."
                        else -> castError(e)
                    }
                )
                DiagLog.log("Cast başlatılamadı (${route.name}, $mime): ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }
    }

    /** Tam ekran oynatıcıdaki ses çubuğu: sürüklerken en fazla saniyede ~6 kez gönderilir. */
    private fun castVolume(level: Float) {
        pendingVolume = level
        castVolumeKnown = level
        cast = cast.copy(volume = level)
        if (volumeSendJob?.isActive == true) return
        volumeSendJob = scope.launch {
            while (true) {
                val v = pendingVolume ?: break
                pendingVolume = null
                withContext(castIo) {
                    runCatching {
                        if (cast.route == CastRoute.DLNA) dlnaUi.selected?.let { dlnaClient.setVolume(it, v) }
                        else castClient.setVolume(v)
                    }
                }
                delay(150)
            }
        }
    }

    /** Hazırlık aşamasını karta yazar (yalnızca hâlâ hazırlanıyorsa). */
    private fun castStage(text: String) = runOnUiThread {
        if (cast.phase == CastPhase.PREPARING) cast = cast.copy(stage = text)
    }

    // ---------- Bildirim ve kilit ekranı (MediaSession) ----------

    private fun setupMediaSession() {
        val ms = android.media.session.MediaSession(this, "TvKumanda")
        ms.setCallback(object : android.media.session.MediaSession.Callback() {
            override fun onPlay() { if (cast.phase == CastPhase.PAUSED || cast.phase == CastPhase.ENDED) castToggle() }
            override fun onPause() { if (cast.phase == CastPhase.PLAYING || cast.phase == CastPhase.BUFFERING) castToggle() }
            override fun onSkipToNext() { castStep(1) }
            override fun onSkipToPrevious() { castStep(-1) }
            override fun onStop() { castStop() }
            override fun onSeekTo(pos: Long) { castSeek(pos / 1000.0) }
        })
        // Yayın sürerken telefonun ses tuşları (ekran kilitliyken de) TV'nin sesini değiştirir
        val vp = object : android.media.VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, 50) {
            override fun onSetVolumeTo(volume: Int) { runOnUiThread { castVolume(volume / 100f); currentVolume = volume } }
            override fun onAdjustVolume(direction: Int) {
                runOnUiThread {
                    val v = ((castVolumeKnown.coerceAtLeast(0f) * 100).toInt() + direction * 2).coerceIn(0, 100)
                    castVolume(v / 100f); currentVolume = v
                }
            }
        }
        ms.setPlaybackToRemote(vp)
        volumeProvider = vp
        mediaSession = ms
    }

    private fun onNotificationAction(a: String) {
        when (a) {
            CastService.ACTION_PLAY, CastService.ACTION_PAUSE -> castToggle()
            CastService.ACTION_NEXT -> castStep(1)
            CastService.ACTION_PREV -> castStep(-1)
            CastService.ACTION_STOP -> castStop()
        }
    }

    private fun releaseMediaSession(ms: android.media.session.MediaSession) {
        if (!ms.isActive) return
        // Etkin kalırsa telefonun ses tuşları yayın bittikten sonra da TV'ye gider
        ms.setPlaybackState(android.media.session.PlaybackState.Builder()
            .setState(android.media.session.PlaybackState.STATE_STOPPED, 0, 0f).build())
        ms.isActive = false
    }

    /** Oynatıcı durumunu bildirime ve kilit ekranına yansıtır. */
    private fun syncMediaSession(c: CastUi) {
        val ms = mediaSession ?: return
        if (c.phase == CastPhase.NONE) {
            releaseMediaSession(ms)
            notifKey = ""
            return
        }
        // Bitti/hata: bildirim kaldırılır (yayın sürmüyor)
        if (c.phase == CastPhase.ENDED || c.phase == CastPhase.ERROR) {
            releaseMediaSession(ms)
            notifKey = ""
            CastService.stop(this)
            return
        }
        val playing = c.phase == CastPhase.PLAYING || c.phase == CastPhase.BUFFERING || c.phase == CastPhase.PREPARING
        val state = when (c.phase) {
            CastPhase.PLAYING -> android.media.session.PlaybackState.STATE_PLAYING
            CastPhase.PAUSED -> android.media.session.PlaybackState.STATE_PAUSED
            else -> android.media.session.PlaybackState.STATE_BUFFERING
        }
        var actions = android.media.session.PlaybackState.ACTION_STOP
        if (c.kind != MediaKind.PHOTO) actions = actions or android.media.session.PlaybackState.ACTION_PLAY or
            android.media.session.PlaybackState.ACTION_PAUSE or android.media.session.PlaybackState.ACTION_PLAY_PAUSE or
            android.media.session.PlaybackState.ACTION_SEEK_TO
        if (c.hasList) actions = actions or android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT or
            android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS
        ms.setPlaybackState(
            android.media.session.PlaybackState.Builder()
                .setActions(actions)
                .setState(state, (c.position * 1000).toLong(), if (c.phase == CastPhase.PLAYING) 1f else 0f)
                .build()
        )
        if (c.volume >= 0f) volumeProvider?.currentVolume = (c.volume * 100).toInt()
        ms.isActive = true

        // Kapak/küçük resim (dosya değişince bir kez yüklenir)
        val item = c.item
        if (item != null && artFor != item.uri) {
            artFor = item.uri
            artBitmap = null
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { runCatching { thumbLib.thumbnail(item, 512) }.getOrNull() }
                if (artFor == item.uri) { artBitmap = bmp; notifKey = ""; syncMediaSession(cast) }
            }
        }
        // Bildirim yalnızca ad/durum değişince güncellenir (konum her saniye değil)
        val key = "${c.title}|$playing|${c.hasList}|${c.kind}|${artBitmap != null}"
        if (key == notifKey) return
        notifKey = key
        ms.setMetadata(
            android.media.MediaMetadata.Builder()
                .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, c.title)
                .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, c.item?.subtitle.orEmpty())
                .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, (c.duration * 1000).toLong())
                .apply { artBitmap?.let { putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                .build()
        )
        CastService.update(this, CastService.Info(
            title = c.title, subtitle = c.item?.subtitle.orEmpty(), playing = playing,
            canSkip = c.hasList, isPhoto = c.kind == MediaKind.PHOTO, art = artBitmap, token = ms.sessionToken
        ))
    }

    // ---------- "Paylaş" ile gelen dosyalar ----------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        intent ?: return
        val uris: List<android.net.Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            )
            Intent.ACTION_SEND_MULTIPLE -> (if (android.os.Build.VERSION.SDK_INT >= 33)
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
            else -> return
        }
        // "TV'ye gönder": her türlü dosya TV'nin Download klasörüne (link paylaşılırsa aşağıda TV'de açılır)
        val viaSend = intent.component?.className?.endsWith(".SendToTv") == true || ShareShortcuts.idOf(intent) == ShareShortcuts.SEND
        if (viaSend && uris.isNotEmpty()) {
            intent.action = null
            if (ShareSend.job?.busy == true) { toast("Önceki gönderim sürüyor; bitince tekrar paylaş"); return }
            ShareSend.job = SendJob(uris, apk = uris.all { ShareSend.isApk(this, it) })
            startShareSend()
            return
        }
        // Link paylaşımı: TV'de açılır
        if (uris.isEmpty() && intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            intent.action = null
            val url = TvTools.extractUrl(text)
            if (url == null) { if (text.isNotBlank()) toast("Paylaşılan metinde link bulunamadı"); return }
            // Doğrudan video adresi Cast ile oynar; YouTube gibi sayfa linkleri eskisi gibi TV'de açılır
            if (CastUrl.isDirect(url)) { castTabTick++; playUrl(url); return }
            if (state == ConnState.CONNECTED) openSharedLink(url)
            else {
                pendingLink = url
                if (state != ConnState.CONNECTING) toast("Önce TV'ye bağlan; bağlanınca link TV'de açılacak")
            }
            return
        }
        intent.action = null      // aynı paylaşım ikinci kez işlenmesin
        if (uris.isEmpty()) return
        val items = uris.mapIndexed { i, u ->
            val mime = contentResolver.getType(u) ?: intent.type ?: ""
            val kind = when {
                mime.startsWith("image") -> MediaKind.PHOTO
                mime.startsWith("audio") -> MediaKind.MUSIC
                else -> MediaKind.VIDEO
            }
            MediaItem(id = -1L - i, uri = u, title = displayName(u) ?: kind.label, subtitle = "",
                mime = mime.ifBlank { kind.fallbackMime }, kind = kind)
        }
        castTabTick++
        // Cihaza bağlıysa hemen oynar; değilse cihaz paneli açılıp aranır, seçince oynar (Serif, 2 Kasım 2026)
        if (castTargetReady()) playShared(items)
        else openCastPanel(if (items.size > 1) "${items.size} dosya" else items.first().title) { playShared(items) }
    }

    // ---------- Cast cihazı (tek cast düğmesi + panel) ----------

    /** Cihaz seçilince çalışacak iş (dokunulan öğe, paylaşılan dosya, dosya seçici). */
    private var pendingPlay: (() -> Unit)? = null
    /** Bu oturumda "Bağlantıyı kes" dendiyse "Otomatik" bağlanma bir daha denenmez. */
    private var castUserDisconnected = false

    private data class LastCast(val dlna: Boolean, val name: String)
    private var lastCast: LastCast? = null

    /** Bağlı cast cihazı var mı (Chromecast ya da DLNA; kumanda bağlantısından bağımsız). */
    private fun castTargetReady(): Boolean =
        if (selectedRoute == CastRoute.DLNA) dlnaUi.selected != null else ccUi.selected != null

    private fun openCastPanel(waiting: String? = null, then: (() -> Unit)? = null) {
        pendingPlay = then
        CastPanel.waiting = waiting
        CastPanel.lastName = lastCast?.name?.takeIf { AppSettings.castRemember != "NONE" }
        CastPanel.open = true
        searchCc(true)
        searchDlna(true)
    }

    private fun closeCastPanel() {
        CastPanel.open = false
        CastPanel.waiting = null
        pendingPlay = null
    }

    /** Cihaz seçildi: panel kapanır, bekleyen iş varsa çalışır. */
    private fun afterCastPick() {
        val p = pendingPlay
        closeCastPanel()
        p?.invoke()
    }

    private fun rememberCast(dlna: Boolean, name: String) {
        lastCast = LastCast(dlna, name)
        prefs.edit().putString("cast_son", (if (dlna) "D" else "C") + "\u0001" + name).apply()
    }

    private fun restoreLastCast() {
        lastCast = prefs.getString("cast_son", null)?.split('\u0001')?.takeIf { it.size == 2 }?.let { LastCast(it[0] == "D", it[1]) }
        // Eski "seçim hatırlansın" kayıtları artık kullanılmaz
        prefs.edit().remove("cc_secim").remove("dlna_secim").apply()
    }

    /** "Otomatik" ayarında aramada son cihaz bulunursa ona bağlanılır. */
    private fun maybeAutoPick() {
        if (AppSettings.castRemember != "AUTO" || castUserDisconnected) return
        if (ccUi.selected != null || dlnaUi.selected != null) return
        val last = lastCast ?: return
        if (last.dlna) dlnaUi.devices.firstOrNull { it.name == last.name }?.let { pickDlna(it) }
        else ccUi.devices.firstOrNull { it.name == last.name }?.let { pickCc(it) }
    }

    /** Bağlantıyı kes: yayın durur, seçim kalkar. */
    private fun disconnectCast() {
        if (cast.phase != CastPhase.NONE) castStop()
        scope.launch(castIo) { runCatching { castClient.close() } }
        ccUi = ccUi.copy(selected = null, useTv = false)
        dlnaUi = dlnaUi.copy(selected = null)
        castUserDisconnected = true
        closeCastPanel()
        DiagLog.log("Cast bağlantısı kesildi")
    }

    private var pendingLink: String? = null

    /** Bekleyen "TV'ye gönder" işini başlatır: bağlı değilse bağlanınca, Standart bağlantıdaysa ADB ister. */
    private fun startShareSend() {
        val job = ShareSend.job ?: return
        if (job.phase != SendPhase.WAITING && job.phase != SendPhase.NEED_ADB) return
        if (state != ConnState.CONNECTED) { job.phase = SendPhase.WAITING; return }
        if (method != ConnMethod.ADB) { job.phase = SendPhase.NEED_ADB; return }
        job.phase = SendPhase.SENDING
        job.progress = 0f
        if (job.install) { startShareInstall(job); return }
        DiagLog.log("Paylaşımdan TV'ye gönderim: ${job.uris.size} dosya")
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { TvFiles.sendFiles(applicationContext, job.uris, { s -> job.stage = s }, { v -> job.progress = v }, TvFiles.TV_DOWNLOAD, job.cancel) }
            }
            r.onFailure { DiagLog.log("Gönderim hatası: ${it.javaClass.simpleName}: ${it.message.orEmpty()}") }
            job.message = when {
                r.isSuccess -> if (job.uris.size > 1) "${job.uris.size} dosya TV'nin Download klasörüne gönderildi" else "Dosya TV'nin Download klasörüne gönderildi"
                job.cancel.cancelled -> "Durduruldu"
                else -> errorText(r.exceptionOrNull()!!)
            }
            job.phase = if (r.isSuccess) SendPhase.DONE else SendPhase.FAILED
        }
    }

    /** Paylaşılan APK'ları sırayla TV'ye kurar (Araçlar › APK yükle ile aynı yol). */
    private fun startShareInstall(job: SendJob) {
        DiagLog.log("Paylaşımdan TV'ye kurulum: ${job.uris.size} APK")
        scope.launch {
            val n = job.uris.size
            var ok = 0
            var lastPkg: String? = null
            var error: Throwable? = null
            for ((i, u) in job.uris.withIndex()) {
                if (job.cancel.cancelled) break
                val name = withContext(Dispatchers.IO) { runCatching { TvFiles.displayName(applicationContext, u) }.getOrDefault("dosya") }
                val prefix = if (n > 1) "(${i + 1}/$n) $name · " else "$name · "
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        TvFiles.installApk(applicationContext, u, { s -> job.stage = prefix + s },
                            { v -> job.progress = if (v < 0f) -1f else (i + v) / n }, job.cancel)
                    }
                }
                r.onSuccess { pkg -> ok++; if (pkg != null) lastPkg = pkg }
                r.onFailure {
                    DiagLog.log("Kurulum hatası ($name): ${it.javaClass.simpleName}: ${it.message.orEmpty()}")
                    error = it
                    if (!job.cancel.cancelled) job.message = (if (n > 1) "$name: " else "") + (it.message ?: errorText(it))
                }
                if (error != null) break
            }
            // Tek uygulama kurulduysa "TV'de aç" çıkar
            job.installedPkg = if (n == 1) lastPkg else null
            when {
                error == null && !job.cancel.cancelled -> {
                    job.message = if (n > 1) "$n uygulama TV'ye kuruldu" else "Kuruldu: ${TvFiles.displayName(applicationContext, job.uris[0])}"
                    job.phase = SendPhase.DONE
                }
                job.cancel.cancelled -> {
                    job.message = if (ok > 0) "Durduruldu ($ok/$n kuruldu)" else "Durduruldu"
                    job.phase = SendPhase.FAILED
                }
                else -> {
                    if (ok > 0) job.message += " ($ok/$n kuruldu)"
                    job.phase = SendPhase.FAILED
                }
            }
        }
    }

    private fun openSharedLink(url: String) {
        scope.launch {
            val r = withContext(io) { runCatching { TvTools.openLink(url) } }
            toast(r.exceptionOrNull()?.message ?: "Link TV'de açılıyor")
        }
    }

    private fun playShared(items: List<MediaItem>) {
        playAlbumId = null
        playFromList(items, 0)
    }

    /** Cast sekmesi açılınca: "Otomatik" ayarındaysa son cihaz sessizce aranır, bulununca bağlanılır. */
    private fun castWarmup() {
        if (AppSettings.castRemember != "AUTO" || castUserDisconnected) return
        if (ccUi.selected != null || dlnaUi.selected != null) return
        val last = lastCast ?: return
        if (last.dlna) searchDlna(true) else searchCc(true)
    }

    private fun ccMissingText() = "Önce cast düğmesinden bir cihaza bağlan"

    /** Seçili Chromecast cihazı (yoksa null). */
    private fun ccOther(): FoundTv? = ccUi.selected

    /** Chromecast yayınının gideceği adres ("" = cihaz seçili değil). Kumanda bağlantısından bağımsız. */
    private fun ccTargetIp(): String = ccUi.selected?.ip ?: ""

    /** Huawei uyumluluk modunda listeye eklenen, kumandanın bağlı olduğu TV (8009 açıksa). */
    private var linkedCastTv: FoundTv? = null

    /** mDNS sonuçlarına bağlı TV'yi ekler (aynı IP zaten bulunduysa tekrar eklemez). */
    private fun withLinkedTv(found: List<FoundTv>): List<FoundTv> {
        val l = linkedCastTv ?: return found
        return if (found.any { it.ip == l.ip }) found else found + l
    }

    /**
     * Huawei uyumluluk modu: mDNS'e güvenmeden, kumandanın bağlı olduğu TV'nin Cast portu (8009) denenir.
     * Eski sürümlerdeki "bağlı TV'nin Chromecast'i" davranışının karşılığı.
     */
    private fun probeLinkedTv() {
        linkedCastTv = null
        if (!AppSettings.castCompat || state != ConnState.CONNECTED || currentIp.isBlank()) return
        val ip = currentIp
        val name = (savedTvs.firstOrNull { it.ip == ip }?.display ?: tvName).ifBlank { "Bağlı TV" }
        scope.launch {
            val open = withContext(Dispatchers.IO) {
                runCatching {
                    TvSocket.create(ip).use { it.connect(java.net.InetSocketAddress(ip, CastClient.PORT), 1500) }
                    true
                }.getOrDefault(false)
            }
            if (!open) { DiagLog.log("Uyumluluk modu: bağlı TV'de Cast portu kapalı"); return@launch }
            linkedCastTv = FoundTv(name, ip)
            ccUi = ccUi.copy(devices = withLinkedTv(ccUi.devices))
            maybeAutoPick()
        }
    }

    /** Ağdaki Chromecast'li cihazları mDNS ile arar (yalnızca "Ara"ya dokununca); seçim kendiliğinden yapılmaz. */
    private fun searchCc(force: Boolean) {
        if (!force && ccDiscovery != null) return
        val d = ccDiscovery ?: TvDiscovery(this, TvDiscovery.CAST_SERVICE_TYPE).also { ccDiscovery = it }
        d.stop()
        ccUi = ccUi.copy(searching = true, devices = emptyList())
        probeLinkedTv()
        d.start { found ->
            // Seçili cihazın adresi değiştiyse güncellenir; başka bir seçim yapılmaz
            val all = withLinkedTv(found)
            val keep = ccUi.selected?.let { s -> all.firstOrNull { it.name == s.name } ?: s }
            ccUi = ccUi.copy(devices = all, selected = keep)
            maybeAutoPick()
        }
        ccSearchJob?.cancel()
        ccSearchJob = scope.launch {
            delay(5_000)
            ccUi = ccUi.copy(searching = false)
            // Arama sürekli açık kalmaz (pil); liste son hâliyle kalır, "Yeniden ara" yeniler
            delay(15_000)
            d.stop()
        }
    }

    /** Chromecast cihazına bağlanır (paneldeki dokunuş ya da "Otomatik"). Bekleyen iş varsa hemen oynar. */
    private fun pickCc(d: FoundTv?) {
        d ?: return
        // Başka cihaza ya da DLNA'ya yayın sürüyorsa durur (aynı anda iki cihaza yayın yok)
        if (cast.phase != CastPhase.NONE && (cast.route == CastRoute.DLNA || ccUi.selected?.ip != d.ip)) castStop()
        ccUi = ccUi.copy(selected = d, useTv = false)
        dlnaUi = dlnaUi.copy(selected = null)
        selectedRoute = CastRoute.CHROMECAST
        castUserDisconnected = false
        rememberCast(false, d.name)
        DiagLog.log("Cast cihazı: Chromecast")
        val waiting = pendingPlay != null
        // Bekleyen iş yoksa bağlantı önceden kurulur; varsa castMedia kendisi kurar
        if (!waiting) scope.launch(castIo) { runCatching { castClient.connect(d.ip) } }
        afterCastPick()
    }

    /** Klasör/albüm listesindeki [index]. öğeyi oynatır. */
    private fun playFromList(list: List<MediaItem>, index: Int, route: CastRoute = selectedRoute, startAt: Double = 0.0) {
        if (list.isEmpty() || index !in list.indices) return
        playlist = list
        playIndex = index
        val item = list[index]
        castMedia(item.uri, item.kind, item.title, item.mime, startAt = startAt, route = route)
    }

    /** Önceki (-1) / sonraki (+1); liste sonunda başa, başında sona döner. */
    private fun castStep(dir: Int) {
        if (playlist.isEmpty()) return
        val n = playlist.size
        castStepTick++                     // galeri listesi yeni öğeyi takip etsin
        val next = if (shuffle && cast.kind == MediaKind.MUSIC && n > 2 && dir > 0) {
            // Karıştır: aynı şarkı art arda gelmesin
            (0 until n).filter { it != playIndex }.random()
        } else ((playIndex + dir) % n + n) % n
        playFromList(playlist, next, cast.route)
    }

    // ---------- DLNA ----------

    /** Kullanıcının başlattığı yeni yayın için yol: en son dokunulan bölüm. */
    private fun nextRoute(): CastRoute = selectedRoute

    /** Ağdaki DLNA oynatıcılarını arar (yalnızca "Ara"ya dokununca); seçim kendiliğinden yapılmaz. */
    private fun searchDlna(force: Boolean) {
        if (dlnaUi.searching) return
        dlnaUi = dlnaUi.copy(searching = true)
        scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { dlnaClient.discover() }.getOrDefault(emptyList()) }
            // Seçili cihaz yeniden bulunduysa güncel bilgisiyle tutulur (aynı ada sahip cihaz, adresi değişmiş olabilir)
            val before = dlnaUi.selected
            val keep = before?.let { s -> found.firstOrNull { it.key == s.key } ?: found.firstOrNull { it.name == s.name } ?: s }
            dlnaUi = DlnaUi(found, keep, searching = false)
            maybeAutoPick()
        }
    }

    /** DLNA cihazını seçer (DLNA'da kalıcı bağlantı yok, seçim yeterli). Bekleyen iş varsa hemen oynar. */
    private fun pickDlna(d: DlnaDevice) {
        if (cast.phase != CastPhase.NONE && (cast.route == CastRoute.CHROMECAST || dlnaUi.selected?.key != d.key)) castStop()
        if (ccUi.selected != null) scope.launch(castIo) { runCatching { castClient.close() } }
        dlnaUi = dlnaUi.copy(selected = d)
        ccUi = ccUi.copy(selected = null, useTv = false)
        selectedRoute = CastRoute.DLNA
        castUserDisconnected = false
        rememberCast(true, d.name)
        DiagLog.log("Cast cihazı: DLNA")
        afterCastPick()
    }

    private fun saveDlna(d: DlnaDevice) {
        prefs.edit().putString("dlna_secim", listOf(d.name, d.ip, d.location, d.avControl, d.rcControl ?: "").joinToString("\u0001")).apply()
    }

    /** DLNA cihazının durumu sorulur; oynattıktan sonra "durdu" bildirimi, dosyanın bittiği anlamına gelir. */
    private suspend fun pollDlna() {
        val dev = dlnaUi.selected ?: return
        val st = withContext(castIo) { runCatching { dlnaClient.status(dev) }.getOrNull() } ?: return
        if (st.playerState == "PLAYING") dlnaSawPlaying = true
        val mapped = if (st.playerState == "IDLE")
            st.copy(idleReason = if (dlnaSawPlaying) "FINISHED" else "") else st
        if (mapped.idleReason == "FINISHED") dlnaSawPlaying = false
        onCastStatus(mapped)
    }

    /** Başka yola geçerken önceki yayını sessizce durdurur. */
    private fun stopRouteQuietly(route: CastRoute) {
        castPollJob?.cancel()
        val dev = dlnaUi.selected
        scope.launch(castIo) { stopRouteBlocking(route, dev) }
    }

    /** [dev]: durdurulacak DLNA cihazı; seçim hemen ardından değişebileceği için önceden alınır. */
    private fun stopRouteBlocking(route: CastRoute, dev: DlnaDevice? = dlnaUi.selected) {
        if (route == CastRoute.DLNA) {
            dev?.let { d -> runCatching { dlnaClient.stop(d) } }
        } else {
            runCatching { castClient.stopApp() }
            runCatching { Thread.sleep(300); castClient.close() }
        }
    }

    // ---------- Biçim uyarısı ----------

    private fun likelyUnsupported(mime: String?, name: String?): Boolean {
        val m = mime.orEmpty().lowercase()
        val ext = name.orEmpty().substringAfterLast('.', "").lowercase()
        return m in setOf("video/x-matroska", "video/x-msvideo", "video/avi", "video/x-ms-wmv", "video/x-flv", "audio/x-ms-wma") ||
            ext in setOf("mkv", "avi", "wmv", "flv", "wma", "rmvb", "ts", "m2ts", "vob")
    }

    /** Uyarıdan sonra "Yine de dene": soru sormadan devam eder (kaldığı yer sorusu yine sorulur). */
    private fun continueCast(uri: android.net.Uri, kind: MediaKind, title: String?, mime: String?, route: CastRoute) {
        skipFormatCheck = true
        castMedia(uri, kind, title, mime, route = route)
    }
    private var skipFormatCheck = false

    // ---------- Altyazı ----------

    private fun subtitleKey(uri: android.net.Uri) = "altyazi_" + uri.toString().hashCode()

    /** Altyazı tuşu: yoksa dosya seç, varsa kaldır; ikisinde de video kaldığı yerden yeniden açılır. */
    private fun subtitleAction() {
        val uri = currentUri ?: return
        if (cast.hasSubtitle) {
            prefs.edit().remove(subtitleKey(uri)).apply()
            reloadCurrent()
        } else runCatching { pickSubtitle.launch(arrayOf("*/*")) }.onFailure { toast("Dosya seçici açılamadı") }
    }

    private fun onSubtitlePicked(sub: android.net.Uri) {
        val uri = currentUri ?: return
        runCatching { contentResolver.takePersistableUriPermission(sub, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.edit().putString(subtitleKey(uri), sub.toString()).apply()
        reloadCurrent()
    }

    private fun reloadCurrent() {
        val uri = currentUri ?: return
        val item = cast.item
        castMedia(uri, cast.kind, item?.title ?: cast.title, item?.mime, startAt = cast.position, askResume = false, route = cast.route)
    }

    // ---------- TV'yi uyandırma ----------

    /** TV uykudaysa uyandırır ve Chromecast'i hazır olana kadar bekler (en fazla ~15 sn). */
    private fun wakeTvIfAsleep(ip: String, waitForCast: Boolean = true) {
        val asleep = when (method) {
            ConnMethod.STANDARD -> atv.isOn == false
            ConnMethod.ADB -> adb.isScreenOn() == false
        }
        if (!asleep) return
        castStage("TV açılıyor…")
        runCatching { remote.key(KEYCODE_WAKEUP) }
        if (!waitForCast) { Thread.sleep(4000); return }
        castClient.close()
        for (i in 0 until 15) {
            Thread.sleep(1000)
            if (runCatching { castClient.connect(ip) }.isSuccess) return
        }
    }

    // ---------- Slayt gösterisi ----------

    private fun toggleSlideshow() {
        slideshow = !slideshow
        cast = cast.copy(slideshow = slideshow)
        if (slideshow) restartSlideTimer() else slideJob?.cancel()
    }

    private fun cycleSlideSec() {
        slideSec = when (slideSec) { 3 -> 5; 5 -> 10; else -> 3 }
        prefs.edit().putInt("slayt_sn", slideSec).apply()
        cast = cast.copy(slideSec = slideSec)
        if (slideshow) restartSlideTimer()
    }

    /** Her fotoğrafta sayaç baştan başlar; önceki/sonraki tuşu slaytı bozmaz. */
    private fun restartSlideTimer() {
        slideJob?.cancel()
        slideJob = scope.launch {
            delay(slideSec * 1000L)
            if (slideshow && cast.kind == MediaKind.PHOTO && playlist.size > 1) castStep(1)
        }
    }

    // ---------- Kaldığın yerden devam ----------

    private fun resumeKey(uri: android.net.Uri) = "konum_" + uri.toString().hashCode()

    /** 1 dakikadan uzun, 30 sn'den fazla izlenmiş ve sonuna 30 sn'den fazla kalmış video hatırlanır. */
    private fun saveResumePosition() {
        val uri = currentUri ?: return
        if (cast.kind != MediaKind.VIDEO) return
        val pos = cast.position
        val dur = cast.duration
        val e = prefs.edit()
        if (dur > 60 && pos > 30 && pos < dur - 30) e.putFloat(resumeKey(uri), pos.toFloat())
        else if (dur > 0 && pos >= dur - 30) e.remove(resumeKey(uri))
        e.apply()
    }

    private fun formatTime(sec: Double): String {
        val t = sec.toLong(); val h = t / 3600; val m = (t % 3600) / 60; val r = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
    }

    /** Şarkı/video bitince ne olacağı (müzikte tekrar moduna göre). */
    private fun onMediaFinished() {
        currentUri?.let { prefs.edit().remove(resumeKey(it)).apply() }   // sonuna kadar izlendi
        currentUri = null
        autoAdvancing = true
        if (cast.kind == MediaKind.MUSIC) {
            when {
                repeatMode == MusicRepeat.ONE -> { playFromList(playlist.ifEmpty { return }, playIndex.coerceAtLeast(0)); return }
                repeatMode == MusicRepeat.OFF && !shuffle && playIndex >= playlist.size - 1 -> {
                    cast = cast.copy(phase = CastPhase.ENDED); castPollJob?.cancel(); return
                }
            }
        }
        if (playlist.size > 1) castStep(1) else cast = cast.copy(phase = CastPhase.ENDED)
    }

    private fun cycleRepeat() {
        repeatMode = when (repeatMode) { MusicRepeat.OFF -> MusicRepeat.ALL; MusicRepeat.ALL -> MusicRepeat.ONE; MusicRepeat.ONE -> MusicRepeat.OFF }
        prefs.edit().putString("tekrar", repeatMode.name).apply()
        cast = cast.copy(repeat = repeatMode)
        toast(when (repeatMode) { MusicRepeat.OFF -> "Tekrar kapalı"; MusicRepeat.ALL -> "Listeyi tekrarla"; MusicRepeat.ONE -> "Bu şarkıyı tekrarla" })
    }

    private fun toggleShuffle() {
        shuffle = !shuffle
        prefs.edit().putBoolean("karistir", shuffle).apply()
        cast = cast.copy(shuffle = shuffle)
        toast(if (shuffle) "Karıştır açık" else "Karıştır kapalı")
    }

    /** 10 saniye ileri/geri; videonun başı ve sonunda durur. */
    private fun castSkip(delta: Double) {
        val max = if (cast.duration > 0) cast.duration else Double.MAX_VALUE
        castSeek((cast.position + delta).coerceIn(0.0, max))
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** İlk yayında bildirim izni istenir (ekran kapalıyken yayının sürdüğünü gösteren bildirim için). */
    private fun askNotificationPermissionOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        if (prefs.getBoolean("notif_asked", false)) return
        prefs.edit().putBoolean("notif_asked", true).apply()
        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun castError(e: Exception): String = when (e) {
        is java.net.ConnectException, is java.net.SocketTimeoutException ->
            "TV'nin Chromecast'ine bağlanılamadı (TV'de Chromecast açık mı?)"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun displayName(uri: android.net.Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Oynatırken TV'den saniyede bir konum bilgisi istenir. */
    private fun startCastPolling() {
        castPollJob?.cancel()
        castPollJob = scope.launch {
            while (isActive) {
                delay(1000)
                // DLNA cihazları kendiliğinden durum bildirmez; "hazırlanıyor" aşamasında da sorulur
                val dlnaPreparing = cast.route == CastRoute.DLNA && cast.phase == CastPhase.PREPARING
                if (dlnaPreparing || cast.phase == CastPhase.PLAYING || cast.phase == CastPhase.BUFFERING || cast.phase == CastPhase.PAUSED) {
                    if (cast.route == CastRoute.DLNA) pollDlna() else withContext(castIo) { castClient.refresh() }
                    if (++saveCounter % 10 == 0) saveResumePosition()   // 10 sn'de bir konum kaydı
                }
            }
        }
    }

    private fun onCastStatus(st: CastClient.Status) {
        if (cast.phase == CastPhase.NONE) return
        // Fotoğraf gösterilirken alıcı durumu "duraklatılmış" ya da "boşta" bildirebilir
        if (cast.kind == MediaKind.PHOTO && st.idleReason != "ERROR") {
            cast = cast.copy(phase = CastPhase.PLAYING)
            return
        }
        // Yeni dosya yüklenirken önceki dosyanın "bitti/kesildi" bildirimleri yok sayılır
        if (cast.phase == CastPhase.PREPARING && st.playerState == "IDLE") return
        // Bitince sıradaki kendiliğinden başlar (liste sonunda başa döner)
        if (st.playerState == "IDLE" && st.idleReason == "FINISHED" &&
            (playlist.size > 1 || (cast.kind == MediaKind.MUSIC && repeatMode == MusicRepeat.ONE && playlist.isNotEmpty()))) {
            onMediaFinished()
            return
        }
        val phase = when (st.playerState) {
            "PLAYING" -> CastPhase.PLAYING
            "PAUSED" -> CastPhase.PAUSED
            "BUFFERING", "LOADING" -> CastPhase.BUFFERING
            else -> when (st.idleReason) {
                "FINISHED" -> CastPhase.ENDED
                "ERROR" -> CastPhase.ERROR
                "CANCELLED", "INTERRUPTED" -> CastPhase.ENDED
                // Fotoğraflar gösterilirken alıcı oynatıcıyı boşta bildirebilir
                else -> if (cast.kind == MediaKind.PHOTO && cast.phase != CastPhase.PREPARING) CastPhase.PLAYING else cast.phase
            }
        }
        cast = cast.copy(
            phase = phase,
            position = st.currentTime,
            duration = if (st.duration > 0) st.duration else cast.duration,
            error = if (phase == CastPhase.ERROR) "TV dosyayı oynatamadı (biçim desteklenmiyor olabilir)" else ""
        )
        if (phase == CastPhase.ENDED || phase == CastPhase.ERROR) {
            castPollJob?.cancel()
            CastService.stop(this)
        }
    }

    /** TV'deki oynatıcı TV'den kapatıldı ya da yerini başka uygulama aldı: yayın bitti. */
    private fun onCastAppClosed() {
        if (cast.route != CastRoute.CHROMECAST) return
        if (cast.phase != CastPhase.PLAYING && cast.phase != CastPhase.PAUSED && cast.phase != CastPhase.BUFFERING) return
        saveResumePosition()
        slideshow = false
        slideJob?.cancel()
        castPollJob?.cancel()
        cast = cast.copy(phase = CastPhase.ENDED, slideshow = false)   // bildirim ve ses tuşları: syncMediaSession
        DiagLog.log("TV'deki oynatıcı kapandı, yayın bitti")
    }

    /** Oynatıcı kapandıktan ya da hatadan sonra "oynat": aynı dosya kaldığı yerden yeniden gönderilir. */
    private fun replayCurrent(): Boolean {
        val uri = currentUri ?: cast.item?.uri ?: return false
        val at = cast.position.takeIf { cast.kind != MediaKind.PHOTO && (cast.duration <= 0 || it < cast.duration - 5) } ?: 0.0
        castMedia(uri, cast.kind, cast.title, currentMime ?: cast.item?.mime, startAt = at, askResume = false, route = cast.route)
        return true
    }

    private fun onCastClosed(reason: String) {
        castPollJob?.cancel()
        CastService.stop(this)
        if (cast.phase != CastPhase.NONE && cast.phase != CastPhase.ENDED && cast.phase != CastPhase.ERROR) {
            cast = cast.copy(phase = CastPhase.ERROR, error = "Chromecast bağlantısı koptu")
            DiagLog.log("Chromecast bağlantısı oynatma sırasında koptu: $reason")
        }
    }

    private fun castToggle() {
        val playing = cast.phase == CastPhase.PLAYING || cast.phase == CastPhase.BUFFERING
        val playerGone = cast.route == CastRoute.CHROMECAST && !castClient.hasReceiver
        if ((cast.phase == CastPhase.ERROR || (cast.phase == CastPhase.ENDED && playerGone)) && replayCurrent()) return
        if (cast.phase == CastPhase.ENDED) { castSeek(0.0); return }
        cast = cast.copy(phase = if (playing) CastPhase.PAUSED else CastPhase.PLAYING)
        castCommand({ if (playing) pause() else play() }, { d -> if (playing) pause(d) else play(d) })
    }

    private fun castSeek(seconds: Double) {
        cast = cast.copy(position = seconds)
        castCommand({ seek(seconds) }, { d -> seek(d, seconds) })
    }

    private fun castStop() {
        castGen++
        val stoppedRoute = cast.route
        saveResumePosition()
        currentUri = null
        slideshow = false
        slideJob?.cancel()
        castPollJob?.cancel()
        cast = CastUi()
        playlist = emptyList()
        playIndex = -1
        playAlbumId = null
        CastService.stop(this)
        val stoppedDev = dlnaUi.selected
        scope.launch(castIo) {
            // TV'deki oynatıcı da kapatılır; bekleme ekranı kalmaz
            stopRouteBlocking(stoppedRoute, stoppedDev)
            mediaServer.stop()
        }
    }

    private fun castCommand(action: CastClient.() -> Unit, dlnaAction: DlnaClient.(DlnaDevice) -> Unit = {}) {
        val route = cast.route
        scope.launch {
            try {
                withContext(castIo) {
                    if (route == CastRoute.DLNA) dlnaUi.selected?.let { dlnaClient.dlnaAction(it) }
                    else castClient.action()
                }
                if (castPollJob?.isActive != true) startCastPolling()
            } catch (e: Exception) {
                toast("Cast: ${e.message ?: e.javaClass.simpleName}")
                DiagLog.log("Cast komutu gitmedi (${route.name}): ${e.javaClass.simpleName}: ${e.message.orEmpty()}")
            }
        }
    }

    // ---------- Sesli komut ----------

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun methodLabel() = if (method == ConnMethod.ADB) "ADB" else "Standart"

    private fun onMic() {
        if (micActive) { stopMic(); return }
        if (state != ConnState.CONNECTED) { toast("Önce TV'ye bağlan"); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else startMic()
    }

    private fun startMic() {
        // Standart bağlantıda ses doğrudan TV'nin sesli aramasına akar; desteklenmiyorsa
        // ya da ADB'de, ses telefonda yazıya çevrilip TV'ye arama olarak gönderilir.
        if (method == ConnMethod.STANDARD && atv.supportsVoice) {
            startVoiceStream()
        } else {
            startPhoneRecognition()
        }
    }

    private fun stopMic() {
        micStop = true
        recognizer?.stopListening()
    }

    /**
     * Standart: mikrofon → 8 kHz / 16 bit / mono PCM → TV (referans: androidtvremote2 voice).
     * Kayıt, telefonun desteklediği bir hızda açılır ve 8 kHz'e dönüştürülür; kısık ses yükseltilir.
     */
    @SuppressLint("MissingPermission")
    private fun openRecorder(): Pair<AudioRecord, Int>? {
        val sources = listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        val rates = listOf(16000, 48000, 44100, 8000)
        for (src in sources) for (rate in rates) {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val r = runCatching {
                AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate * 2 / 5))
            }.getOrNull() ?: continue
            if (r.state == AudioRecord.STATE_INITIALIZED) return r to rate
            r.release()
        }
        return null
    }

    private val VOICE_BLOCK = 16 * 1024
    private val KEYCODE_WAKEUP = 224

    private fun startVoiceStream() {
        micStop = false
        micActive = true
        Thread({
            var rec: AudioRecord? = null
            var sentBytes = 0
            var peak = 0f
            var stage = "mikrofon açılıyor"
            try {
                val opened = openRecorder() ?: throw IllegalStateException("Mikrofon açılamadı")
                rec = opened.first
                val rate = opened.second
                val resampler = VoiceDsp.Resampler(rate, RemoteMsg.VOICE_SAMPLE_RATE)
                val agc = VoiceDsp.AutoGain()
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("Mikrofon kullanımda")

                // Mikrofon hazır olduktan sonra TV'de oturumu aç; ses kaybolmasın
                stage = "TV oturumu bekleniyor"
                val sid = atv.startVoice()
                stage = "ses gönderiliyor"
                val buf = ByteArray(rate / 10 * 2)          // 100 ms
                val pending = ByteArrayOutputStream()
                val start = System.currentTimeMillis()
                var heard = false
                var lastLoud = start
                while (!micStop) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) break
                    val pcm8k = agc.process(resampler.process(VoiceDsp.toShorts(buf, n)))
                    pending.write(VoiceDsp.toBytes(pcm8k))
                    val level = VoiceDsp.level(pcm8k)
                    peak = maxOf(peak, level)
                    runOnUiThread { micLevel = level }
                    val now = System.currentTimeMillis()
                    if (level > 0.08f) { heard = true; lastLoud = now }
                    // Referans örnekle aynı: tam 16 KB (8 kHz'de 1 sn) parçalar
                    while (pending.size() >= VOICE_BLOCK) {
                        val all = pending.toByteArray()
                        atv.sendVoice(sid, all.copyOfRange(0, VOICE_BLOCK))
                        sentBytes += VOICE_BLOCK
                        pending.reset()
                        pending.write(all, VOICE_BLOCK, all.size - VOICE_BLOCK)
                    }
                    // Konuşma bitince (1,5 sn sessizlik) ya da hiç konuşulmazsa kendiliğinden dur
                    if (heard && now - lastLoud > 1500) break
                    if (!heard && now - start > 6000) break
                    if (now - start > 15000) break
                }
                if (pending.size() > 0) {
                    atv.sendVoice(sid, pending.toByteArray())
                    sentBytes += pending.size()
                }
                atv.endVoice(sid)
                stage = "bitti"
            } catch (e: Exception) {
                stage = "hata: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                // Yalnızca gerçek sorunlarda kullanıcıya bilgi ver
                val problem = when {
                    stage.startsWith("hata") -> "Sesli komut: ${stage.removePrefix("hata: ")}"
                    sentBytes == 0 -> "Mikrofondan ses alınamadı"
                    peak < 0.05f -> "Ses çok kısık algılandı, telefona daha yakın konuş"
                    else -> null
                }
                if (problem != null) runOnUiThread { toast(problem) }
                runCatching { rec?.stop() }
                runCatching { rec?.release() }
                runOnUiThread { micActive = false; micLevel = 0f }
            }
        }, "voice").start()
    }

    /** ADB (ve sesi desteklemeyen TV'ler): telefonda yazıya çevir, TV'de ara. */
    private fun startPhoneRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Bu telefonda konuşma tanıma bulunamadı")
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        micStop = false
        micActive = true
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { micLevel = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    toast("Ses anlaşılamadı, tekrar dene")
                } else if (error != SpeechRecognizer.ERROR_CLIENT) {
                    toast("Konuşma tanıma hatası ($error)")
                }
                finishRecognition()
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!text.isNullOrBlank()) {
                    toast("“$text”")
                    sendRecognized(text)
                }
                finishRecognition()
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        )
    }

    private fun finishRecognition() {
        recognizer?.destroy()
        recognizer = null
        micActive = false
        micLevel = 0f
    }

    private fun sendRecognized(text: String) {
        if (method == ConnMethod.ADB) {
            run { (this as? TvRemote)?.voiceSearch(text) }
        } else {
            // Ses aktarımı olmayan Standart TV: arama ekranını aç, metni yaz
            scope.launch {
                try {
                    withContext(io) { atv.key(RemoteMsg.KEYCODE_SEARCH) }
                    delay(1500)
                    withContext(io) { atv.text(text) }
                } catch (e: Exception) {
                    toast("Gönderilemedi: ${e.message}")
                }
            }
        }
    }

    // Telefonun ses tuşları TV'nin sesini kontrol eder (Ayarlar'dan kapatılabilir)
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (state == ConnState.CONNECTED && AppSettings.volumeKeys &&
            (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                key(if (code == KeyEvent.KEYCODE_VOLUME_UP) Keys.VOL_UP else Keys.VOL_DOWN)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) PhonePlayer.stop()
        micStop = true
        recognizer?.destroy()
        scope.cancel()
        saveResumePosition()
        castPollJob?.cancel()
        slideJob?.cancel()
        CastService.stop(this)
        ccDiscovery?.stop()
        adb.dropLink()   // ölü hatta takılmış iş, aşağıdaki kapatmaları bekletmesin
        Thread { adb.close(); atv.release(); io.close(); castClient.close(); mediaServer.stop(); castIo.close() }.start()
    }
}

data class UiState(
    val state: ConnState,
    val message: String,
    val tvName: String,
    val fastMode: Boolean,
    val apps: List<TvApp>,
    val volume: Int?,
    val volumeMax: Int,
    val volumeTick: Int,
    val method: ConnMethod,
    val pairing: Boolean,
    val pairingError: String,
    val savedTvs: List<SavedTv>,
    val micActive: Boolean,
    val typing: Boolean,
    val typingSeed: String,
    val typingSeedTick: Int,
    val imeReady: Boolean,
    val typingHint: String = "",
    /** Artınca alt menü Cast sekmesine geçer (Paylaş ile dosya gelince). */
    val castTabTick: Int = 0,
    /** TV'de çalan medya (yalnızca ADB). */
    /** TV sessizde mi; bilinmiyorsa null. */
    val muted: Boolean? = null
)

/**
 * Kayıtlı bir TV. Aynı TV (aynı IP) tek kayıttır; [method] en son çalışan bağlantı türüdür.
 * [nick] kullanıcının verdiği ad (boşsa model adı), [mac] Wi-Fi ile uyandırmak için (ADB'de öğrenilir).
 */
data class SavedTv(val ip: String, val name: String, val method: ConnMethod, val nick: String = "", val mac: String = "") {
    val display: String get() = nick.ifBlank { name.removePrefix("TPV ").ifBlank { ip } }

    companion object {
        fun load(json: String?): List<SavedTv> = runCatching {
            val arr = org.json.JSONArray(json ?: "[]")
            val all = (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                SavedTv(
                    o.getString("ip"),
                    o.optString("name", o.getString("ip")),
                    runCatching { ConnMethod.valueOf(o.optString("method", "ADB")) }.getOrDefault(ConnMethod.ADB),
                    o.optString("nick", ""),
                    o.optString("mac", "")
                )
            }
            // Eski sürümler aynı TV'yi her bağlantı türü için ayrı kaydediyordu: tek kayıtta birleştirilir
            all.groupBy { it.ip }.map { (_, list) ->
                val first = list.first()
                first.copy(
                    name = list.firstOrNull { it.method == ConnMethod.ADB }?.name ?: first.name,
                    nick = list.firstNotNullOfOrNull { it.nick.ifBlank { null } } ?: "",
                    mac = list.firstNotNullOfOrNull { it.mac.ifBlank { null } } ?: ""
                )
            }
        }.getOrDefault(emptyList())

        fun save(list: List<SavedTv>): String = org.json.JSONArray().apply {
            list.forEach {
                put(org.json.JSONObject().put("ip", it.ip).put("name", it.name).put("method", it.method.name).put("nick", it.nick).put("mac", it.mac))
            }
        }.toString()
    }
}

/** Wake-on-LAN: kapalı (bekleme modundaki) TV'ye "uyan" paketi gönderir. */
object WakeOnLan {
    fun send(mac: String, ip: String) {
        val m = mac.split(':', '-').map { it.toInt(16).toByte() }
        require(m.size == 6) { "MAC adresi bilinmiyor" }
        val packet = ByteArray(6) { 0xFF.toByte() } + (0 until 16).flatMap { m }.toByteArray()
        val targets = listOf("255.255.255.255", ip.substringBeforeLast('.') + ".255", ip)
        java.net.DatagramSocket().use { s ->
            s.broadcast = true
            repeat(3) {
                for (t in targets) for (port in listOf(9, 7)) runCatching {
                    s.send(java.net.DatagramPacket(packet, packet.size, java.net.InetAddress.getByName(t), port))
                }
                Thread.sleep(100)
            }
        }
    }
}
