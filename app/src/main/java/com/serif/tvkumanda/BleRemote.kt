package com.serif.tvkumanda

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Bluetooth kumanda modu (deneysel): telefon, Wi-Fi'sız bir cihaza (ör. kumandası kayıp Mi TV Stick)
 * düşük enerjili Bluetooth (BLE) kumanda + klavye olarak görünür. HID over GATT; telefonun
 * "HID cihazı" desteğine (bazı üreticilerde kapalı) bağlı değildir.
 *
 * Eşleşme: Mi kumandası Home+Menu ile eşleşme moduna girince "Xiaomi RC" / "MI RC" adıyla sinyal yayar,
 * Stick bu adı görünce kendiliğinden eşleşir. Telefon bu süre boyunca Bluetooth adını bu adlara çevirip
 * sırayla dener; süre bitince ya da durdurulunca eski adı geri koyar. Ayrıntılar: docs/notlar/bluetooth-kumanda.md
 */
@SuppressLint("MissingPermission")
object BleRemote {
    enum class Phase { OFF, PAIRING, WAITING, CONNECTED }

    var phase by mutableStateOf(Phase.OFF); private set
    /** Ekranda gösterilen kısa durum cümlesi. */
    var status by mutableStateOf(""); private set
    /** Eşleşmede şu an denenen ad. */
    var tryingName by mutableStateOf<String?>(null); private set
    /** Bağlı cihazın adı. */
    var hostName by mutableStateOf<String?>(null); private set
    /** Eşleşme penceresinin bitişi (ms), geri sayım için. */
    var pairingUntil by mutableStateOf(0L); private set

    /** Denenecek adlar: Google'ın kumanda hizmeti "Xiaomi RC" arar; kumandanın kısa yayın adı "MI RC". */
    val PAIR_NAMES = listOf("MI RC", "Xiaomi RC")
    private const val PAIR_WINDOW_MS = 120_000L
    private const val NAME_SLOT_MS = 15_000L
    private const val RECONNECT_MS = 60_000L
    private const val PREFS = "bt_remote"

    private val SERVICE_HID = uuid16(0x1812)
    private val SERVICE_DIS = uuid16(0x180A)
    private val SERVICE_BAS = uuid16(0x180F)
    private val CCCD = uuid16(0x2902)
    private val REPORT_REF = uuid16(0x2908)
    /** Kumandanın normal yayınındaki üretici alanı "FF 00 00" (kimlik 0x0000, boş içerik).
     *  "FF 00 01" (0x0100) güç tuşunun uyandırma sinyalidir; v0.180'de yanlışlıkla o gönderiliyordu. */
    private const val MI_MANUFACTURER = 0x0000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var app: Context? = null
    private var server: BluetoothGattServer? = null
    private var host: BluetoothDevice? = null
    private var reports = mapOf<Int, BluetoothGattCharacteristic>()
    private var battery: BluetoothGattCharacteristic? = null
    private val values = java.util.concurrent.ConcurrentHashMap<Any, ByteArray>()
    private var advertising: AdvertiseCallback? = null
    private var cycleJob: Job? = null
    private var sentAck: CompletableDeferred<Unit>? = null
    private val sendQueue = Channel<Pair<Int, ByteArray>>(Channel.UNLIMITED)
    private var bondReceiverOn = false

    init {
        // Tuşlar sırayla gider: her bildirimin gönderildiği onaylanmadan sonraki gönderilmez
        scope.launch(Dispatchers.IO) {
            for ((id, data) in sendQueue) {
                val s = server ?: continue
                val h = host ?: continue
                val ch = reports[id] ?: continue
                val ack = CompletableDeferred<Unit>().also { sentAck = it }
                val ok = runCatching {
                    if (Build.VERSION.SDK_INT >= 33) s.notifyCharacteristicChanged(h, ch, false, data) == BluetoothGatt.GATT_SUCCESS
                    else { @Suppress("DEPRECATION") run { ch.value = data; s.notifyCharacteristicChanged(h, ch, false) } }
                }.getOrDefault(false)
                if (ok) withTimeoutOrNull(300) { ack.await() }
                delay(12)
            }
        }
    }

    // ---------------- Hazırlık ----------------

    /** Android 12+ için istenmesi gereken izinler (öncekilerde kurulumda verilir). */
    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        else emptyArray()

    fun hasPermissions(context: Context) = permissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun adapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    /** Bluetooth kapalı mı (açılması istenecek). */
    fun isOff(context: Context) = adapter(context)?.isEnabled != true

    /** Telefon bu modu yapabiliyor mu? null = evet, değilse sebebi. */
    fun unsupportedReason(context: Context): String? {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE))
            return "Bu telefonda düşük enerjili Bluetooth (BLE) yok."
        val a = adapter(context) ?: return "Bu telefonda Bluetooth bulunamadı."
        if (a.isEnabled && (!a.isMultipleAdvertisementSupported || a.bluetoothLeAdvertiser == null))
            return "Bu telefon kendini Bluetooth cihazı gibi tanıtamıyor (BLE yayın desteği yok)."
        return null
    }

    /** Kayıtlı (daha önce eşleşmiş) cihaz var mı. */
    fun hasSavedHost(context: Context) = prefs(context).getString("host", null) != null

    // ---------------- Başlat / durdur ----------------

    /** Eşleşme modu: 2 dakika boyunca Mi kumandası adlarıyla sırayla yayın yapar. */
    fun startPairing(context: Context) {
        if (!prepare(context)) return
        cycleJob?.cancel()
        phase = Phase.PAIRING
        pairingUntil = System.currentTimeMillis() + PAIR_WINDOW_MS
        DiagLog.log("BT kumanda: eşleşme başladı")
        cycleJob = scope.launch {
            var i = 0
            while (System.currentTimeMillis() < pairingUntil && phase == Phase.PAIRING) {
                val name = PAIR_NAMES[i % PAIR_NAMES.size]
                tryingName = name
                status = "\"$name\" adıyla görünüyor…"
                setName(name)
                advertise(withName = true)
                delay(minOf(NAME_SLOT_MS, pairingUntil - System.currentTimeMillis()).coerceAtLeast(0))
                i++
            }
            if (phase == Phase.PAIRING) {
                stopAdvertising()
                restoreName()
                tryingName = null
                phase = Phase.WAITING
                status = "Eşleşme olmadı. Stick'in yanında tekrar dene."
                DiagLog.log("BT kumanda: eşleşme süresi doldu")
            }
        }
    }

    /** Daha önce eşleşmiş cihaza yeniden bağlanma: 1 dakika yayın + doğrudan bağlanma denemesi. */
    fun reconnect(context: Context) {
        if (!prepare(context)) return
        cycleJob?.cancel()
        restoreName()
        phase = Phase.WAITING
        status = "Bağlanıyor…"
        val saved = prefs(context).getString("host", null)
        val a = adapter(context)
        if (saved != null && a != null && BluetoothAdapter.checkBluetoothAddress(saved)) {
            runCatching { server?.connect(a.getRemoteDevice(saved), false) }
        }
        cycleJob = scope.launch {
            advertise(withName = false)
            delay(RECONNECT_MS)
            if (phase == Phase.WAITING) {
                stopAdvertising()
                status = "Bağlanamadı. Stick açık ve yakında mı?"
            }
        }
    }

    /** Her şeyi kapatır; telefonun Bluetooth adını geri koyar. */
    fun stop() {
        cycleJob?.cancel()
        stopAdvertising()
        restoreName()
        runCatching { host?.let { server?.cancelConnection(it) } }
        runCatching { server?.close() }
        server = null; host = null; reports = emptyMap(); battery = null; values.clear()
        hostName = null; tryingName = null
        phase = Phase.OFF
        status = ""
        DiagLog.log("BT kumanda: kapatıldı")
    }

    /** Uygulama çökerse ya da kapanırsa ad Mi kumandası adında kalmasın: açılışta geri konur. */
    fun restoreNameIfLeft(context: Context) {
        app = context.applicationContext
        if (phase == Phase.OFF) restoreName()
    }

    // ---------------- Tuş gönderme ----------------

    fun send(key: HidKeys.Key) = sendPress(HidKeys.press(key))

    /** Metni harf harf yazar. Yazılamayan harfler atlanır (çağıran önceden uyarır). */
    fun type(text: String) {
        for (c in text) HidKeys.press(c)?.let { sendPress(it) }
    }

    private fun sendPress(p: HidKeys.Press) {
        if (phase != Phase.CONNECTED) return
        sendQueue.trySend(p.reportId to p.down)
        sendQueue.trySend(p.reportId to p.up)
    }

    // ---------------- İç işler ----------------

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** GATT sunucusunu (bir kez) kurar. Olmazsa durum cümlesini yazar ve false döner. */
    private fun prepare(context: Context): Boolean {
        val ctx = context.applicationContext
        app = ctx
        unsupportedReason(ctx)?.let { status = it; return false }
        if (!hasPermissions(ctx)) { status = "Bluetooth izni verilmedi."; return false }
        if (isOff(ctx)) { status = "Önce telefonun Bluetooth'unu aç."; return false }
        registerBondReceiver(ctx)
        if (server != null) return true
        val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val s = runCatching { manager.openGattServer(ctx, callback) }.getOrNull()
        if (s == null) { status = "Bluetooth sunucusu açılamadı."; DiagLog.log("BT kumanda: openGattServer null"); return false }
        server = s
        pendingServices.clear()
        pendingServices.addAll(listOf(hidService(), deviceInfoService(), batteryService()))
        addNextService()
        return true
    }

    // Servisler sırayla eklenir (Android aynı anda birden fazlasını kabul etmez)
    private val pendingServices = ArrayDeque<BluetoothGattService>()
    private fun addNextService() {
        val next = pendingServices.removeFirstOrNull() ?: return
        if (server?.addService(next) != true) DiagLog.log("BT kumanda: servis eklenemedi ${next.uuid}")
    }

    private fun hidService(): BluetoothGattService {
        val s = BluetoothGattService(SERVICE_HID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        // HID bilgisi: sürüm 1.11, ülke yok, uzaktan uyandırma + normalde bağlanabilir
        s.addCharacteristic(readOnly(0x2A4A, byteArrayOf(0x11, 0x01, 0x00, 0x03), encrypted = false))
        s.addCharacteristic(readOnly(0x2A4B, HidKeys.REPORT_MAP, encrypted = true))
        s.addCharacteristic(
            BluetoothGattCharacteristic(uuid16(0x2A4C), BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED)
        )
        val mode = BluetoothGattCharacteristic(uuid16(0x2A4E),
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED)
        values[mode] = byteArrayOf(0x01)
        s.addCharacteristic(mode)
        val map = HashMap<Int, BluetoothGattCharacteristic>()
        for ((id, size) in listOf(HidKeys.CONSUMER_ID to 2, HidKeys.KEYBOARD_ID to 8)) {
            val r = BluetoothGattCharacteristic(uuid16(0x2A4D),
                BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED)
            values[r] = ByteArray(size)
            r.addDescriptor(cccd())
            val ref = BluetoothGattDescriptor(REPORT_REF, BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED)
            values[ref] = byteArrayOf(id.toByte(), 0x01)   // giriş raporu
            r.addDescriptor(ref)
            s.addCharacteristic(r)
            map[id] = r
        }
        reports = map
        return s
    }

    private fun deviceInfoService(): BluetoothGattService {
        val s = BluetoothGattService(SERVICE_DIS, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        s.addCharacteristic(readOnly(0x2A29, "Xiaomi".toByteArray(), encrypted = false))
        // PnP kimliği: orijinal Mi kumandasından okunan değer (Bluetooth SIG, 0x2717 / 0x32B9)
        s.addCharacteristic(readOnly(0x2A50, byteArrayOf(0x01, 0x17, 0x27, 0xB9.toByte(), 0x32, 0x09, 0xD7.toByte()), encrypted = false))
        return s
    }

    private fun batteryService(): BluetoothGattService {
        val s = BluetoothGattService(SERVICE_BAS, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val b = BluetoothGattCharacteristic(uuid16(0x2A19),
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ)
        values[b] = byteArrayOf(100)
        b.addDescriptor(cccd())
        s.addCharacteristic(b)
        battery = b
        return s
    }

    private fun readOnly(uuid: Int, value: ByteArray, encrypted: Boolean) =
        BluetoothGattCharacteristic(uuid16(uuid), BluetoothGattCharacteristic.PROPERTY_READ,
            if (encrypted) BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED else BluetoothGattCharacteristic.PERMISSION_READ
        ).also { values[it] = value }

    private fun cccd() = BluetoothGattDescriptor(CCCD,
        BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED
    ).also { values[it] = byteArrayOf(0, 0) }

    private fun uuid16(v: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(java.util.Locale.ROOT, v))

    /** Bağlanan cihaz HID kısmımızla konuşunca "kumandamızın sahibi" sayılır (saat vb. başka cihazlar karışmasın). */
    private fun claimHost(device: BluetoothDevice) {
        if (host?.address == device.address && phase == Phase.CONNECTED) return
        host = device
        hostName = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: device.address
        phase = Phase.CONNECTED
        status = "Bağlandı: $hostName"
        cycleJob?.cancel()
        stopAdvertising()
        tryingName = null
        DiagLog.log("BT kumanda: bağlandı (${if (runCatching { device.bondState }.getOrNull() == BluetoothDevice.BOND_BONDED) "eşleşmiş" else "eşleşme sürüyor"})")
        // Eşleşme bitene kadar ad Mi kumandası adında kalır; bitince geri konur (bond alıcısı)
        if (runCatching { device.bondState }.getOrNull() == BluetoothDevice.BOND_BONDED) onBonded(device)
        // Eşleşme haberi hiç gelmezse de ad en geç 30 sn sonra geri konur
        scope.launch { delay(30_000); if (phase != Phase.PAIRING) restoreName() }
    }

    private fun onBonded(device: BluetoothDevice) {
        app?.let { prefs(it).edit().putString("host", device.address).apply() }
        scope.launch { delay(5_000); if (phase != Phase.PAIRING) restoreName() }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (status != BluetoothGatt.GATT_SUCCESS) DiagLog.log("BT kumanda: servis hatası $status")
            scope.launch { addNextService() }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            scope.launch {
                val st = if (newState == BluetoothProfile.STATE_CONNECTED) "bağlandı" else if (newState == BluetoothProfile.STATE_DISCONNECTED) "ayrıldı" else "durum $newState"
                if (phase != Phase.OFF) DiagLog.log("BT kumanda: cihaz $st: ${label(device)} (durum kodu $status)")
                if (newState == BluetoothProfile.STATE_DISCONNECTED && device.address == host?.address) {
                    host = null; hostName = null
                    if (phase == Phase.CONNECTED) {
                        phase = Phase.WAITING
                        this@BleRemote.status = "Bağlantı koptu. Yeniden bağlanıyor…"
                        DiagLog.log("BT kumanda: bağlantı koptu")
                        app?.let { reconnect(it) }
                    }
                }
            }
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, ch: BluetoothGattCharacteristic) {
            if (ch.uuid == uuid16(0x2A4B)) scope.launch { claimHost(device) }
            respondRead(device, requestId, offset, values[ch])
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, d: BluetoothGattDescriptor) {
            respondRead(device, requestId, offset, values[d])
        }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int, ch: BluetoothGattCharacteristic,
                                                  preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            if (value != null && ch.uuid == uuid16(0x2A4E)) values[ch] = value
            if (responseNeeded) runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) }
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, d: BluetoothGattDescriptor,
                                              preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            if (value != null) values[d] = value
            if (d.uuid == CCCD && d.characteristic?.uuid == uuid16(0x2A4D)) scope.launch { claimHost(device) }
            if (responseNeeded) runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) }
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            sentAck?.complete(Unit)
        }
    }

    private fun respondRead(device: BluetoothDevice, requestId: Int, offset: Int, value: ByteArray?) {
        val v = value ?: ByteArray(0)
        val slice = if (offset >= v.size) ByteArray(0) else v.copyOfRange(offset, v.size)
        runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice) }
    }

    private fun registerBondReceiver(ctx: Context) {
        if (bondReceiverOn) return
        bondReceiverOn = true
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                @Suppress("DEPRECATION")
                val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                if (i.action == BluetoothDevice.ACTION_PAIRING_REQUEST) {
                    val v = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
                    DiagLog.log("BT kumanda: eşleşme isteği: ${label(d)}, tür ${pairingVariant(v)}")
                    return
                }
                val st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                if (phase != Phase.OFF) DiagLog.log("BT kumanda: eşleşme durumu ${label(d)}: ${bondText(st)}")
                if (st == BluetoothDevice.BOND_BONDED && (d.address == host?.address || phase == Phase.PAIRING)) {
                    DiagLog.log("BT kumanda: eşleşme tamam")
                    onBonded(d)
                }
            }
        }, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_PAIRING_REQUEST) },
            ContextCompat.RECEIVER_EXPORTED)
    }

    /** Kayıt için cihaz: adı + adresin son iki baytı (tam adres kayda yazılmaz). */
    private fun label(d: BluetoothDevice): String {
        val n = runCatching { d.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "adsız"
        return "$n (…${d.address.takeLast(5)})"
    }

    private fun bondText(st: Int) = when (st) {
        BluetoothDevice.BOND_BONDED -> "eşleşti"
        BluetoothDevice.BOND_BONDING -> "eşleşiyor"
        BluetoothDevice.BOND_NONE -> "eşleşmedi / bırakıldı"
        else -> st.toString()
    }

    private fun pairingVariant(v: Int) = when (v) {
        BluetoothDevice.PAIRING_VARIANT_PIN -> "PIN"
        BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION -> "kod onayı (iki tarafta onay)"
        2 -> "kod girişi"
        3 -> "onay (kodsuz)"
        else -> "$v"
    }

    // ---------------- Yayın ----------------

    private fun advertise(withName: Boolean) {
        stopAdvertising()
        val a = app?.let { adapter(it) } ?: return
        val adv = a.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        // Ana sinyalde "kumandayım" (HID) + üretici alanı; ad, TV sorunca verilen tarama yanıtında
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_HID))
            .addManufacturerData(MI_MANUFACTURER, ByteArray(0))
            .build()
        val resp = AdvertiseData.Builder().setIncludeDeviceName(withName).build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                DiagLog.log("BT kumanda: yayın başladı (ad: ${if (withName) runCatching { a.name }.getOrNull() else "yok"})")
            }
            override fun onStartFailure(errorCode: Int) {
                DiagLog.log("BT kumanda: yayın başlamadı ($errorCode)")
                scope.launch { status = "Bluetooth yayını başlamadı (hata $errorCode)." }
            }
        }
        advertising = cb
        runCatching { adv.startAdvertising(settings, data, resp, cb) }
            .onFailure { DiagLog.log("BT kumanda: yayın hatası ${it.javaClass.simpleName}") }
    }

    private fun stopAdvertising() {
        val cb = advertising ?: return
        advertising = null
        runCatching { app?.let { adapter(it) }?.bluetoothLeAdvertiser?.stopAdvertising(cb) }
    }

    // ---------------- Telefonun Bluetooth adı ----------------

    private suspend fun setName(name: String) {
        val ctx = app ?: return
        val a = adapter(ctx) ?: return
        val current = runCatching { a.name }.getOrNull()
        if (current == name) return
        // Kullanıcının kendi adı yalnızca bir kez saklanır (Mi adlarından biri saklanmaz)
        if (current != null && current !in PAIR_NAMES && prefs(ctx).getString("orig_name", null) == null)
            prefs(ctx).edit().putString("orig_name", current).apply()
        runCatching { a.setName(name) }
        // Ad değişimi birkaç yüz ms sürebilir; yayın yeni adla başlasın
        repeat(15) { if (runCatching { a.name }.getOrNull() == name) return; delay(100) }
        DiagLog.log("BT kumanda: telefonun adı değişmedi (şu an: ${runCatching { a.name }.getOrNull()})")
    }

    private fun restoreName() {
        val ctx = app ?: return
        val p = prefs(ctx)
        val orig = p.getString("orig_name", null) ?: return
        val a = adapter(ctx) ?: return
        if (!hasPermissions(ctx) || !a.isEnabled) return
        val current = runCatching { a.name }.getOrNull()
        if (current in PAIR_NAMES) { if (runCatching { a.setName(orig) }.getOrDefault(false)) p.edit().remove("orig_name").apply() }
        else p.edit().remove("orig_name").apply()   // ad zaten başka (kullanıcı değiştirmiş ya da geri konmuş)
    }
}
