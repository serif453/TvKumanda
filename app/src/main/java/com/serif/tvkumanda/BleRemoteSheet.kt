package com.serif.tvkumanda

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Araçlar → Deneysel → "Bluetooth kumanda": Wi-Fi'sız cihazı (kumandası kayıp Mi TV Stick gibi)
 * telefondan Bluetooth ile yönetir. Mantık [BleRemote]'ta; pencere kapansa da bağlantı sürer, "Kapat" ile biter.
 */
@Composable
internal fun BleRemoteTool() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }   // izin / Bluetooth açılınca yeniden bak
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { tick++ }
    LaunchedEffect(Unit) { BleRemote.restoreNameIfLeft(context) }

    val unsupported = remember(tick) { BleRemote.unsupportedReason(context) }
    val hasPerm = remember(tick) { BleRemote.hasPermissions(context) }
    val btOff = remember(tick) { BleRemote.isOff(context) }
    val phase = BleRemote.phase
    val connected = phase == BleRemote.Phase.CONNECTED

    Column(Modifier.verticalScroll(rememberScrollState())) {
        when {
            unsupported != null -> {
                Text(unsupported, color = Pal.Red, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Text("Bu telefonla Bluetooth kumanda modu kullanılamıyor.", color = Pal.Sub, fontSize = 13.sp)
                return@Column
            }
            !hasPerm -> {
                Text("Telefonun kendini Bluetooth kumanda olarak gösterebilmesi için \"Yakındaki cihazlar\" izni gerekli.",
                    color = Pal.Sub, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                MainButton("İzin ver") { perms.launch(BleRemote.permissions()) }
                return@Column
            }
            btOff -> {
                Text("Telefonun Bluetooth'u kapalı.", color = Pal.Sub, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                MainButton("Bluetooth'u aç") {
                    runCatching { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                }
                return@Column
            }
        }

        StatusCard()
        Spacer(Modifier.height(14.dp))

        when (phase) {
            BleRemote.Phase.PAIRING -> SecondaryButton("Eşleşmeyi durdur", Modifier.fillMaxWidth()) { BleRemote.stop() }
            BleRemote.Phase.CONNECTED -> SecondaryButton("Kapat", Modifier.fillMaxWidth()) { BleRemote.stop() }
            else -> {
                MainButton("Eşleşmeyi başlat") { BleRemote.startPairing(context) }
                if (BleRemote.hasSavedHost(context)) {
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton("Eşleşmiş cihaza bağlan", Modifier.fillMaxWidth()) { BleRemote.reconnect(context) }
                }
                if (phase == BleRemote.Phase.WAITING) {
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton("Kapat", Modifier.fillMaxWidth()) { BleRemote.stop() }
                }
            }
        }

        if (!connected) {
            Spacer(Modifier.height(14.dp))
            Text(
                "1. Telefonu Stick'in (ya da TV'nin) hemen yanına koy.\n" +
                    "2. \"Eşleşmeyi başlat\"a bas. Telefon 2 dakika boyunca, Home+Menu'ye basılmış bir Mi kumandası gibi görünür.\n" +
                    "3. Telefonda eşleşme sorusu çıkarsa \"Eşleştir\"e dokun.\n" +
                    "Bu sürede telefonun Bluetooth adı geçici olarak değişir, sonra eski haline döner.",
                color = Pal.Sub, fontSize = 12.sp, lineHeight = 17.sp
            )
        }

        Spacer(Modifier.height(18.dp))
        Box(Modifier.alpha(if (connected) 1f else 0.4f)) { Pad(enabled = connected) }
        Spacer(Modifier.height(18.dp))
        TypeBox(enabled = connected)
    }
}

@Composable
private fun StatusCard() {
    val phase = BleRemote.phase
    // Eşleşmede geri sayım
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(phase) { while (phase == BleRemote.Phase.PAIRING) { now = System.currentTimeMillis(); delay(1000) } }
    val (color, title) = when (phase) {
        BleRemote.Phase.OFF -> Pal.Sub to "Kapalı"
        BleRemote.Phase.PAIRING -> Pal.Amber to "Eşleşme bekleniyor · ${((BleRemote.pairingUntil - now) / 1000).coerceAtLeast(0)} sn"
        BleRemote.Phase.WAITING -> Pal.Amber to "Bağlı değil"
        BleRemote.Phase.CONNECTED -> Pal.Green to "Bağlı"
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pal.Btn).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = Pal.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (BleRemote.status.isNotBlank()) Text(BleRemote.status, color = Pal.Sub, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Pad(enabled: Boolean) {
    val k = { key: HidKeys.Key -> if (enabled) BleRemote.send(key) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundKey(Icons.AutoMirrored.Outlined.ArrowBack, "Geri", 56.dp) { k(HidKeys.Key.BACK) }
            RoundKey(Icons.Outlined.Home, "Ana ekran", 56.dp) { k(HidKeys.Key.HOME) }
            RoundKey(Icons.Outlined.Menu, "Menü", 56.dp) { k(HidKeys.Key.MENU) }
        }
        Spacer(Modifier.height(14.dp))
        RoundKey(Icons.Outlined.KeyboardArrowUp, null, 60.dp) { k(HidKeys.Key.UP) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundKey(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, null, 60.dp) { k(HidKeys.Key.LEFT) }
            Spacer(Modifier.width(12.dp))
            RoundKey(null, "OK", 76.dp, big = true) { k(HidKeys.Key.OK) }
            Spacer(Modifier.width(12.dp))
            RoundKey(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, 60.dp) { k(HidKeys.Key.RIGHT) }
        }
        RoundKey(Icons.Outlined.KeyboardArrowDown, null, 60.dp) { k(HidKeys.Key.DOWN) }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundKey(Icons.Outlined.Remove, "Ses −", 52.dp) { k(HidKeys.Key.VOL_DOWN) }
            RoundKey(Icons.AutoMirrored.Outlined.VolumeOff, "Sessiz", 52.dp) { k(HidKeys.Key.MUTE) }
            RoundKey(Icons.Outlined.PlayArrow, "Oynat", 52.dp) { k(HidKeys.Key.PLAY_PAUSE) }
            RoundKey(Icons.Outlined.Add, "Ses +", 52.dp) { k(HidKeys.Key.VOL_UP) }
        }
    }
}

/** Yuvarlak tuş; [label] yalnızsa tuşun içine, simgeyle birlikteyse altına yazılır. */
@Composable
private fun RoundKey(icon: ImageVector?, label: String?, size: Dp, big: Boolean = false, onClick: () -> Unit) {
    val inter = remember { MutableInteractionSource() }
    val pressed by inter.collectIsPressedAsState()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).clip(CircleShape)
                .background(if (big) (if (pressed) Pal.Blue.copy(alpha = 0.8f) else Pal.Blue) else if (pressed) Pal.BtnPressed else Pal.Btn)
                .pressable(inter, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            if (icon != null) Icon(icon, label, tint = if (big) Color.White else Pal.Text, modifier = Modifier.size(size * 0.45f))
            else if (label != null) Text(label, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        if (icon != null && label != null) {
            Spacer(Modifier.height(5.dp))
            Text(label, color = Pal.Sub, fontSize = 11.sp)
        }
    }
}

@Composable
private fun TypeBox(enabled: Boolean) {
    var text by remember { mutableStateOf("") }
    val bad = remember(text) { HidKeys.unsupported(text) }
    Text("TV'ye yaz", color = Pal.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text("Önce TV'de yazı kutusunu seç (ör. Wi-Fi şifresi), sonra buraya yazıp gönder.", color = Pal.Sub, fontSize = 12.sp)
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = text, onValueChange = { text = it }, singleLine = true, enabled = enabled,
        placeholder = { Text("Yazılacak metin", color = Pal.Sub) },
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Pal.Text, unfocusedTextColor = Pal.Text, disabledTextColor = Pal.Sub,
            focusedBorderColor = Pal.Blue, unfocusedBorderColor = Pal.Sub.copy(alpha = 0.5f), cursorColor = Pal.Blue
        )
    )
    if (bad.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text("Bu harfler Bluetooth klavyeyle yazılamıyor, atlanacak: ${bad.joinToString(" ")}", color = Pal.Amber, fontSize = 12.sp)
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SecondaryButton("⌫ Sil", Modifier.weight(1f), enabled = enabled) { BleRemote.send(HidKeys.Key.BACKSPACE) }
        SecondaryButton("Gönder", Modifier.weight(1f), enabled = enabled && text.isNotEmpty()) { BleRemote.type(text); text = "" }
        SecondaryButton("Enter", Modifier.weight(1f), enabled = enabled) { BleRemote.send(HidKeys.Key.OK) }
    }
}
