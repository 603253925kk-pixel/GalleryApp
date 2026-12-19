package com.cjy.gallery.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 自动添加相册（对标 Google Photos 的「自动添加」）：
 * 自建相册可绑定人物/地点/场景规则，命中的照片虚拟地成为
 * 相册成员——只算成员集合，绝不移动或改写任何照片文件。
 *
 * 增量通知：每相册保存一份已见集合（cacheKey 集合）；后台整理
 * 每轮结束时重算成员，新增 = 当前集合 − 已见集合。规则刚保存
 * 时先把当前成员种入已见集合，避免把存量照片当新增通知。
 */
object AutoAlbums {

    private const val CHANNEL_ID = "auto-albums"
    private const val NOTIF_BASE = 7300

    private fun seenPrefs(context: Context) =
        context.getSharedPreferences("auto_albums_seen", Context.MODE_PRIVATE)

    private fun seenKey(relativePath: String) = "seen_" + relativePath

    /**
     * 移出排除签名：移动会改变路径（cacheKey 随之变化），排除
     * 必须用移动前后不变的签名（文件名+大小+入库时间）。
     */
    fun exclusionKey(item: MediaItem): String =
        "${item.name.lowercase()}|${item.sizeBytes}|${item.dateAddedSec}"

    /** 规则命中的照片 cacheKey 集合（人物∪地点∪场景，减移出排除）。 */
    fun membershipKeys(
        snapshot: PeoplePlaces.Snapshot,
        album: CustomAlbum,
        exclusions: Set<String> = emptySet()
    ): Set<String> {
        if (!album.hasAutoRule) return emptySet()
        val keys = HashSet<String>()
        fun add(item: MediaItem) {
            if (exclusionKey(item) !in exclusions) keys += item.cacheKey
        }
        if (album.autoPersonIds.isNotEmpty()) {
            val wanted = album.autoPersonIds.toSet()
            for (person in snapshot.persons) {
                if (person.id in wanted) {
                    person.items.forEach(::add)
                }
            }
        }
        if (album.autoPlaceIds.isNotEmpty()) {
            val wanted = album.autoPlaceIds.toSet()
            for (place in snapshot.places) {
                if (place.id in wanted) {
                    place.items.forEach(::add)
                }
            }
        }
        if (album.autoSceneKeys.isNotEmpty()) {
            val wanted = album.autoSceneKeys.toSet()
            for (scene in snapshot.scenes) {
                if (scene.key in wanted) {
                    scene.items.forEach(::add)
                }
            }
        }
        return keys
    }

    /**
     * 各自动相册的成员集合：relativePath -> cacheKeys。
     * 没有任何规则时直接返回空表，不付快照计算成本。
     */
    suspend fun autoKeysByPath(
        context: Context,
        items: List<MediaItem>
    ): Map<String, Set<String>> {
        val ruled = GalleryPrefs.customAlbums(context).filter { it.hasAutoRule }
        if (ruled.isEmpty()) return emptyMap()
        val snapshot = PeoplePlaces.loadSnapshot(context, items)
        return ruled.associate {
            it.relativePath to membershipKeys(
                snapshot, it, GalleryPrefs.autoExclusions(context, it.relativePath)
            )
        }
    }

    /**
     * 规则保存后调用：把当前成员种入已见集合，存量照片不触发
     * 「新增」通知；之后新命中的照片才通知。
     */
    suspend fun seedSeen(context: Context, album: CustomAlbum) {
        if (!album.hasAutoRule) {
            clearSeen(context, album.relativePath)
            return
        }
        withContext(Dispatchers.IO) {
            val items = MediaRepository.loadMedia(context)
                .filter { !it.isTrashed }
            val snapshot = PeoplePlaces.loadSnapshot(context, items)
            saveSeen(
                context, album.relativePath,
                membershipKeys(snapshot, album, GalleryPrefs.autoExclusions(context, album.relativePath))
            )
        }
    }

    fun clearSeen(context: Context, relativePath: String) {
        seenPrefs(context).edit().remove(seenKey(relativePath)).apply()
    }

    private fun saveSeen(context: Context, relativePath: String, keys: Set<String>) {
        seenPrefs(context).edit()
            .putStringSet(seenKey(relativePath), HashSet(keys))
            .apply()
    }

    /**
     * 后台整理每轮结束时调用：重算各自动相册成员，有新增且
     * 通知开关开着时发一条系统通知。已见集合缺失（规则刚建、
     * 尚未种子）时静默种子，不误报存量。
     */
    suspend fun checkAndNotify(context: Context) {
        val ruled = GalleryPrefs.customAlbums(context).filter { it.hasAutoRule }
        if (ruled.isEmpty()) return
        withContext(Dispatchers.IO) {
            val items = MediaRepository.loadMedia(context)
                .filter { !it.isTrashed }
            val snapshot = PeoplePlaces.loadSnapshot(context, items)
            val prefs = seenPrefs(context)
            for (album in ruled) {
                val current = membershipKeys(
                    snapshot, album,
                    GalleryPrefs.autoExclusions(context, album.relativePath)
                )
                val seen = prefs.getStringSet(seenKey(album.relativePath), null)
                if (seen == null) {
                    saveSeen(context, album.relativePath, current)
                    continue
                }
                val added = current - seen
                if (added.isNotEmpty() && album.autoNotify) {
                    notifyAdded(context, album, added.size)
                }
                // 已见集合跟随当前成员：被移出人物的照片下次
                // 重新命中时算新增，正常新增只通知一次。
                saveSeen(context, album.relativePath, current)
            }
        }
    }

    private fun notifyAdded(context: Context, album: CustomAlbum, count: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java)
            ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "自动添加",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val launch = context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?.apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP }
        val pending = launch?.let {
            PendingIntent.getActivity(
                context,
                album.relativePath.hashCode(),
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle("自动添加")
            .setContentText("已自动添加 $count 张照片到「${album.name}」")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setAutoCancel(true)
            .apply { if (pending != null) setContentIntent(pending) }
            .build()
        runCatching {
            nm.notify(
                NOTIF_BASE + (album.relativePath.hashCode() and 0x3FF),
                notification
            )
        }
    }

    /**
     * 徽标文案：自动添加 · 婷婷（多项时「等N项」）。
     * 快照未就绪时退化为「自动添加」。
     */
    fun badgeLabel(
        album: CustomAlbum,
        snapshot: PeoplePlaces.Snapshot?
    ): String? {
        if (!album.hasAutoRule) return null
        val names = mutableListOf<String>()
        if (snapshot != null) {
            val persons = snapshot.persons.associateBy { it.id }
            album.autoPersonIds.forEach { id ->
                persons[id]?.let { names += it.displayName }
            }
            val places = snapshot.places.associateBy { it.id }
            album.autoPlaceIds.forEach { id ->
                places[id]?.let { names += it.name }
            }
            val scenes = snapshot.scenes.associateBy { it.key }
            album.autoSceneKeys.forEach { key ->
                scenes[key]?.let { names += it.name }
            }
        }
        if (names.isEmpty()) return "自动添加"
        val total = album.autoPersonIds.size + album.autoPlaceIds.size +
            album.autoSceneKeys.size
        return if (total <= 1) {
            "自动添加 · ${names.first()}"
        } else {
            "自动添加 · ${names.first()}等${total}项"
        }
    }
}
