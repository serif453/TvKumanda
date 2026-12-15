package com.serif.tvkumanda

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size

/** "Tüm …" kutucuğunun kimliği (gerçek klasör kimlikleriyle çakışmaz). */
private const val ALL_ID = Long.MIN_VALUE

// Sütun adları eski Android sürümlerinde de aynıdır (MediaColumns sabitleri Android 10+)
private const val COL_BUCKET = "bucket_id"
private const val COL_BUCKET_NAME = "bucket_display_name"
private const val COL_DURATION = "duration"

/** Telefondaki bir medya dosyası. */
data class MediaItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val subtitle: String,
    val mime: String,
    val kind: MediaKind,
    val durationMs: Long = 0,
    val albumId: Long = 0
)

/** Albüm (fotoğraf/video klasörü ya da müzik albümü). */
data class MediaAlbum(
    val id: Long,
    val name: String,
    val count: Int,
    val cover: MediaItem,
    val items: List<MediaItem>
)

/**
 * Telefonun medya kütüphanesini (MediaStore) okur: fotoğraf ve videolar klasörlere,
 * müzikler albümlere göre gruplanır. Küçük resimler bellekte önbelleğe alınır.
 * Tüm işlevler bloklayıcıdır; arka plan iş parçacığından çağrılmalıdır.
 */
class MediaLibrary private constructor(private val context: Context) {

    companion object {
        @Volatile private var shared: MediaLibrary? = null
        /** Uygulamada tek okuyucu: Cast sekmesi, bildirim kapağı ve DLNA sunucusu aynı önbelleği kullanır. */
        fun get(context: Context): MediaLibrary =
            shared ?: synchronized(this) { shared ?: MediaLibrary(context.applicationContext).also { shared = it } }
    }

    private val prefs = context.getSharedPreferences("medya", Context.MODE_PRIVATE)

    /**
     * Bu tür için istenecek izinler. Fotoğraf ve video kullanıcıya tek izin olarak
     * görünür ("Fotoğraflar ve videolar"); ikisi her zaman birlikte istenir, yoksa önce
     * fotoğrafa izin verilince video izni hiç istenmemiş olur.
     */
    fun permissionsFor(kind: MediaKind): Array<String> = when {
        Build.VERSION.SDK_INT >= 33 && kind == MediaKind.MUSIC -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** İzin penceresi açılmadan önce çağrılır ("yalnızca seçilenler" cevabını tanımak için). */
    fun markAsked(kind: MediaKind) {
        if (kind != MediaKind.MUSIC) prefs.edit().putBoolean("gorsel_soruldu", true).apply()
    }

    private fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /**
     * Bu tür okunabilir mi: önce türün kendi izni kontrol edilir. Android 14'teki
     * "yalnızca seçilenler" izni ancak kullanıcı o pencerede bunu seçtiyse sayılır.
     */
    fun hasPermission(kind: MediaKind): Boolean {
        if (Build.VERSION.SDK_INT < 33) return granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val own = when (kind) {
            MediaKind.PHOTO -> Manifest.permission.READ_MEDIA_IMAGES
            MediaKind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
            MediaKind.MUSIC -> Manifest.permission.READ_MEDIA_AUDIO
        }
        if (granted(own)) return true
        return Build.VERSION.SDK_INT >= 34 && kind != MediaKind.MUSIC &&
            prefs.getBoolean("gorsel_soruldu", false) &&
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }

    /** Son okunan klasör listesi (galeriye dönünce anında gösterilir, arkadan yenilenir). */
    private val albumCache = java.util.concurrent.ConcurrentHashMap<MediaKind, List<MediaAlbum>>()

    fun cachedAlbums(kind: MediaKind): List<MediaAlbum>? = albumCache[kind]

    /** Telefondan yeniden okur. Hiçbir şey değişmediyse önceki liste aynen döner (ekran yeniden çizilmesin). */
    fun albums(kind: MediaKind): List<MediaAlbum> {
        // Eklenme zamanı (saniye), "Tüm …" sıralaması için; her okumanın kendi tablosu (aynı anda okumalar çakışmasın)
        val addedAt = HashMap<Long, Long>()
        val fresh = when (kind) {
            MediaKind.PHOTO -> visual(kind, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, addedAt)
            // Videolar zaten en yeniden en eskiye sıralı geliyor
            MediaKind.VIDEO -> visual(kind, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, addedAt)
                .let { withAll("Tüm videolar", it.flatMap { a -> a.items }.sortedByDescending { i -> addedAt[i.id] ?: 0L }, it) }
            MediaKind.MUSIC -> music(addedAt)
                .let { withAll("Tüm müzikler", it.flatMap { a -> a.items }.sortedByDescending { i -> addedAt[i.id] ?: 0L }, it) }
        }
        val old = albumCache[kind]
        if (old != null && old == fresh) return old
        albumCache[kind] = fresh
        return fresh
    }

    /** Listenin başına "Tüm …" kutucuğunu ekler (kapak: en son eklenen). */
    private fun withAll(name: String, all: List<MediaItem>, albums: List<MediaAlbum>): List<MediaAlbum> =
        if (all.isEmpty()) albums
        else listOf(MediaAlbum(ALL_ID, name, all.size, all.first(), all)) + albums

    private fun visual(kind: MediaKind, base: Uri, addedAt: HashMap<Long, Long>): List<MediaAlbum> {
        val cols = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            COL_BUCKET,
            COL_BUCKET_NAME
        )
        if (kind == MediaKind.VIDEO) cols += COL_DURATION
        cols += MediaStore.MediaColumns.DATE_ADDED
        val items = ArrayList<MediaItem>()
        context.contentResolver.query(base, cols.toTypedArray(), null, null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val iBucket = c.getColumnIndexOrThrow(COL_BUCKET)
            val iBucketName = c.getColumnIndexOrThrow(COL_BUCKET_NAME)
            val iDur = if (kind == MediaKind.VIDEO) c.getColumnIndex(COL_DURATION) else -1
            val iAdded = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                if (iAdded >= 0) addedAt[id] = c.getLong(iAdded)
                items += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    title = c.getString(iName) ?: "",
                    subtitle = c.getString(iBucketName) ?: "",
                    mime = c.getString(iMime) ?: kind.fallbackMime,
                    kind = kind,
                    durationMs = if (iDur >= 0) c.getLong(iDur) else 0,
                    albumId = c.getLong(iBucket)
                )
            }
        }
        return group(items) { it.subtitle.ifBlank { "Diğer" } }
    }

    private fun music(addedAt: HashMap<Long, Long>): List<MediaAlbum> {
        val albumNames = HashMap<Long, String>()
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val cols = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATE_ADDED
        )
        val items = ArrayList<MediaItem>()
        context.contentResolver.query(base, cols, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.ALBUM} COLLATE NOCASE, ${MediaStore.Audio.Media.TRACK}")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                addedAt[id] = c.getLong(7)
                val artist = c.getString(2)?.takeIf { it != "<unknown>" } ?: ""
                items += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    title = c.getString(1) ?: "",
                    subtitle = artist,
                    mime = c.getString(5) ?: MediaKind.MUSIC.fallbackMime,
                    kind = MediaKind.MUSIC,
                    durationMs = c.getLong(6),
                    albumId = c.getLong(4)
                )
                albumNames[c.getLong(4)] = c.getString(3) ?: ""
            }
        }
        return group(items) { albumNames[it.albumId].orEmpty().ifBlank { "Bilinmeyen albüm" } }
    }

    private fun group(items: List<MediaItem>, name: (MediaItem) -> String): List<MediaAlbum> =
        items.groupBy { it.albumId }.map { (id, list) ->
            MediaAlbum(id, name(list.first()), list.size, list.first(), list)
        }.sortedByDescending { it.count }

    // ---------------- Küçük resimler ----------------

    // Uygulamaya ayrılan belleğin 1/6'sı (en az 24, en çok 96 MB): geri kaydırınca resimler yeniden yüklenmesin
    private val thumbs = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6).coerceIn(24L shl 20, 96L shl 20).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    // Müzikte kapak albüm başına bir kez yüklenir (albümdeki her şarkı için ayrı ayrı değil)
    private fun thumbKey(item: MediaItem, px: Int) =
        if (item.kind == MediaKind.MUSIC && item.albumId != 0L) "MUSIC-ALBUM:${item.albumId}:$px" else if (item.id < 0) "${item.uri}:$px"   // paylaşılan dosyaların numarası her paylaşımda baştan başlar
        else "${item.kind}:${item.id}:$px"

    /** Önbellekte hazır küçük resim (yüklemez; ekranda boş kutu titremesin diye). */
    fun cachedThumbnail(item: MediaItem, px: Int = 320): Bitmap? = thumbs.get(thumbKey(item, px))

    /** Küçük resim (yoksa null). Müzikte albüm kapağı. */
    fun thumbnail(item: MediaItem, px: Int = 320): Bitmap? {
        val key = thumbKey(item, px)
        thumbs.get(key)?.let { return it }
        val bmp = runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.loadThumbnail(item.uri, Size(px, px), null)
            } else legacyThumbnail(item)
        }.getOrNull() ?: return null
        thumbs.put(key, bmp)
        return bmp
    }

    /**
     * Telefonda tam ekran görüntüleyici için fotoğraf: uzun kenarı ~[maxPx] olacak kadar küçültülür
     * (2'nin kuvvetiyle; en boy oranı bozulmaz). Yön (EXIF) düzeltilir. Bloklayıcıdır.
     */
    fun fullImage(item: MediaItem, maxPx: Int = 2048): Bitmap? = runCatching {
        fun sample(w: Int, h: Int) = imageSample(w, h, maxPx)
        if (Build.VERSION.SDK_INT >= 28) {
            val src = android.graphics.ImageDecoder.createSource(context.contentResolver, item.uri)
            android.graphics.ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                dec.setTargetSampleSize(sample(info.size.width, info.size.height))
            }
        } else {
            val cr = context.contentResolver
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(item.uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight) }
            val bmp = cr.openInputStream(item.uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
                ?: return@runCatching null
            val deg = cr.openInputStream(item.uri)?.use {
                android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
            }.let { when (it) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f } }
            if (deg == 0f) bmp
            else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, android.graphics.Matrix().apply { postRotate(deg) }, true)
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun legacyThumbnail(item: MediaItem): Bitmap? = when (item.kind) {
        MediaKind.PHOTO -> MediaStore.Images.Thumbnails.getThumbnail(
            context.contentResolver, item.id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        MediaKind.VIDEO -> MediaStore.Video.Thumbnails.getThumbnail(
            context.contentResolver, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        MediaKind.MUSIC -> runCatching {
            val art = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), item.albumId)
            context.contentResolver.openInputStream(art)?.use { android.graphics.BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }
}

/** Görüntünün uzun kenarını ~[maxPx] yapacak küçültme oranı (2'nin kuvveti); baştan küçük açılınca bellek harcanmaz. */
internal fun imageSample(w: Int, h: Int, maxPx: Int): Int {
    val s = maxOf(w, h); var ss = 1
    while (s / ss > maxPx * 5 / 4) ss *= 2
    return ss
}

/** En fazla [limit] bayt okur; dosya daha büyükse belleği doldurmadan hata verir. */
internal fun java.io.InputStream.readAtMost(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (true) {
        val n = read(buf)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > limit) throw java.io.IOException("Dosya çok büyük, yanlış dosya seçilmiş olabilir")
        out.write(buf, 0, n)
    }
}
