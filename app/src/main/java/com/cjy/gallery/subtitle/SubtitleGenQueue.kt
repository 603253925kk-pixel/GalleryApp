package com.cjy.gallery.subtitle

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cjy.gallery.data.SearchDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Background subtitle generation queue.
 *
 * Generation (audio extraction → ASR → optional translation) runs in a
 * WorkManager foreground worker so the user can keep watching, switch
 * videos, or leave the app. The queue is persisted, items process one
 * at a time, and each item checkpoints its extracted WAV plus partial
 * cues so a killed process resumes mid-recognition. Pause is
 * cooperative (checked between ASR chunks); thermal throttling pauses
 * automatically and resumes when the device cools.
 */
object SubtitleGenQueue {

    data class GenItem(
        val cacheKey: String,
        val uri: String,
        val name: String,
        val modelId: String,
        val translate: Boolean,
        val durationMs: Long = 0L,
        val batchId: String? = null,
        val batchName: String? = null,
        /** Automatic retries already spent on transient relay failures. */
        val retryCount: Int = 0,
        /** Wall-clock time the next automatic retry becomes due (0 = due now). */
        val nextRetryAtMs: Long = 0L
    )

    data class ItemState(
        val item: GenItem,
        val stage: String = "排队中",
        val fraction: Float = 0f,
        val active: Boolean = false,
        val paused: Boolean = false,
        val error: String? = null,
        val done: Boolean = false,
        /** Waiting out an automatic-retry backoff (not failed). */
        val retrying: Boolean = false
    )

    /** Automatic retries per item before a transient failure turns terminal. */
    const val MAX_AUTO_RETRIES = 5

    /** Backoff before retry [retryCount] (1-based): 5s → 15s → 45s → 2min. */
    fun retryDelayMs(retryCount: Int): Long = when (retryCount) {
        1 -> 5_000L
        2 -> 15_000L
        3 -> 45_000L
        else -> 120_000L
    }

    private val _state = MutableStateFlow<List<ItemState>>(emptyList())
    val state: StateFlow<List<ItemState>> = _state

    /** One failed member of a batch, for the summary card. */
    data class BatchFailedItem(
        val cacheKey: String,
        val name: String,
        val error: String
    )

    /** Whole-batch progress snapshot for the queue settings card. */
    data class BatchSummary(
        val batchId: String,
        val batchName: String,
        val planned: Int,
        val skipped: Int,
        val succeeded: Int,
        val failed: Int,
        val cancelled: Int,
        val active: Int,
        val queued: Int,
        val finished: Boolean,
        val failedItems: List<BatchFailedItem>
    )

    data class BatchEnqueueResult(
        val batchId: String?,
        val queued: Int,
        val adopted: Int,
        val activeSkipped: Int
    )

    private val _batchState = MutableStateFlow<List<BatchSummary>>(emptyList())
    val batchState: StateFlow<List<BatchSummary>> = _batchState

    private const val PREFS = "subtitle_gen_queue"
    private const val KEY_QUEUE = "queue_json"
    private const val KEY_BATCHES = "batches_json"
    private const val KEY_PAUSED = "paused"
    private const val KEY_CANCELLED = "cancelled_keys"
    const val WORK_NAME = "subtitle-gen-queue"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var memoryQueue: List<GenItem>? = null

    @Synchronized
    fun loadQueue(context: Context): List<GenItem> {
        memoryQueue?.let { return it }
        val raw = prefs(context).getString(KEY_QUEUE, null)
        val loaded = if (raw == null) {
            emptyList()
        } else {
            runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        add(genItemFromJson(arr.getJSONObject(i)))
                    }
                }
            }.getOrDefault(emptyList())
        }
        memoryQueue = loaded
        // Process-restart recovery: rebuild batch summaries from
        // the persisted batch records (and re-send any finished
        // batch's completion notification that never went out).
        refreshBatchStateLocked(context)
        return loaded
    }

    @Synchronized
    private fun saveQueue(context: Context, queue: List<GenItem>) {
        val arr = JSONArray()
        queue.forEach { item -> arr.put(genItemToJson(item)) }
        prefs(context).edit().putString(KEY_QUEUE, arr.toString()).apply()
        memoryQueue = queue.toList()
    }

    private fun genItemToJson(item: GenItem): JSONObject = JSONObject()
        .put("cacheKey", item.cacheKey)
        .put("uri", item.uri)
        .put("name", item.name)
        .put("modelId", item.modelId)
        .put("translate", item.translate)
        .put("durationMs", item.durationMs)
        .put("batchId", item.batchId ?: "")
        .put("batchName", item.batchName ?: "")
        .put("retryCount", item.retryCount)
        .put("nextRetryAtMs", item.nextRetryAtMs)

    private fun genItemFromJson(o: JSONObject): GenItem = GenItem(
        cacheKey = o.getString("cacheKey"),
        uri = o.getString("uri"),
        name = o.optString("name"),
        modelId = o.optString("modelId"),
        translate = o.optBoolean("translate"),
        durationMs = o.optLong("durationMs"),
        // Old persisted queues have no batch fields: optString
        // yields "" and ifEmpty maps it back to null.
        batchId = o.optString("batchId").ifEmpty { null },
        batchName = o.optString("batchName").ifEmpty { null },
        // Pre-retry persisted queues default to a fresh budget.
        retryCount = o.optInt("retryCount").coerceAtLeast(0),
        nextRetryAtMs = o.optLong("nextRetryAtMs").coerceAtLeast(0L)
    )

    // ---- Batch (album-level) generation bookkeeping ----
    //
    // A batch record tracks one enqueueBatch call: how many items
    // were planned, the terminal outcome of each member, and the
    // failed members' GenItems so they can be retried. Records
    // persist in KEY_BATCHES next to the queue; every read/write
    // happens under this object's monitor (the same lock domain
    // as the queue), so batch and queue state cannot race.

    private class BatchFailedRecord(
        val cacheKey: String,
        val name: String,
        val error: String,
        val item: GenItem?
    )

    private class BatchRecord(
        val batchId: String,
        val batchName: String,
        val skipped: Int,
        var planned: Int,
        val createdAt: Long,
        var notified: Boolean,
        val outcomes: MutableMap<String, String> = mutableMapOf(),
        val failedItems: MutableList<BatchFailedRecord> = mutableListOf()
    )

    @Volatile
    private var memoryBatches: MutableList<BatchRecord>? = null

    private fun loadBatchesLocked(context: Context): MutableList<BatchRecord> {
        memoryBatches?.let { return it }
        val loaded = mutableListOf<BatchRecord>()
        val raw = prefs(context).getString(KEY_BATCHES, null)
        if (raw != null) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    // One corrupt record must not lose the rest.
                    runCatching { batchFromJson(arr.getJSONObject(i)) }
                        .getOrNull()?.let { loaded.add(it) }
                }
            }
        }
        memoryBatches = loaded
        return loaded
    }

    private fun saveBatchesLocked(context: Context) {
        val arr = JSONArray()
        loadBatchesLocked(context).forEach { arr.put(batchToJson(it)) }
        prefs(context).edit().putString(KEY_BATCHES, arr.toString()).apply()
    }

    private fun batchToJson(batch: BatchRecord): JSONObject {
        val outcomes = JSONObject()
        batch.outcomes.forEach { (key, value) -> outcomes.put(key, value) }
        val failed = JSONArray()
        batch.failedItems.forEach { f ->
            failed.put(
                JSONObject()
                    .put("cacheKey", f.cacheKey)
                    .put("name", f.name)
                    .put("error", f.error)
                    .put("item", f.item?.let { genItemToJson(it) } ?: JSONObject())
            )
        }
        return JSONObject()
            .put("batchId", batch.batchId)
            .put("batchName", batch.batchName)
            .put("skipped", batch.skipped)
            .put("planned", batch.planned)
            .put("createdAt", batch.createdAt)
            .put("notified", batch.notified)
            .put("outcomes", outcomes)
            .put("failedItems", failed)
    }

    private fun batchFromJson(o: JSONObject): BatchRecord {
        val outcomes = mutableMapOf<String, String>()
        o.optJSONObject("outcomes")?.let { oo ->
            val keys = oo.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                outcomes[key] = oo.optString(key)
            }
        }
        val failed = mutableListOf<BatchFailedRecord>()
        o.optJSONArray("failedItems")?.let { arr ->
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val item = f.optJSONObject("item")
                    ?.let { runCatching { genItemFromJson(it) }.getOrNull() }
                failed.add(
                    BatchFailedRecord(
                        cacheKey = f.optString("cacheKey"),
                        name = f.optString("name"),
                        error = f.optString("error"),
                        item = item
                    )
                )
            }
        }
        return BatchRecord(
            batchId = o.getString("batchId"),
            batchName = o.optString("batchName"),
            skipped = o.optInt("skipped"),
            planned = o.optInt("planned"),
            createdAt = o.optLong("createdAt"),
            notified = o.optBoolean("notified"),
            outcomes = outcomes,
            failedItems = failed
        )
    }

    /**
     * Recompute [batchState] from the batch records plus the live
     * item states, and fire the one-time completion notification
     * for any batch that just finished (or finished while the
     * process was dead). Caller must hold this object's monitor.
     */
    private fun refreshBatchStateLocked(context: Context) {
        val batches = loadBatchesLocked(context)
        if (batches.isEmpty()) {
            if (_batchState.value.isNotEmpty()) _batchState.value = emptyList()
            return
        }
        val states = _state.value
        var dirty = false
        val summaries = batches.sortedByDescending { it.createdAt }.map { batch ->
            val succeeded = batch.outcomes.values.count { it == "done" }
            val failed = batch.outcomes.values.count { it == "failed" }
            val cancelled = batch.outcomes.values.count { it == "cancelled" }
            val finished = batch.planned > 0 &&
                succeeded + failed + cancelled >= batch.planned
            // Live members: still generating or waiting. Finished
            // entries lingering in _state (done/error) are already
            // counted through outcomes, so exclude them here.
            val members = states.filter {
                it.item.batchId == batch.batchId && !it.done && it.error == null
            }
            val active = members.count { it.active }
            if (finished && !batch.notified) {
                notifyBatchFinished(context, batch, succeeded, failed, cancelled)
                batch.notified = true
                dirty = true
            }
            BatchSummary(
                batchId = batch.batchId,
                batchName = batch.batchName,
                planned = batch.planned,
                skipped = batch.skipped,
                succeeded = succeeded,
                failed = failed,
                cancelled = cancelled,
                active = active,
                queued = members.size - active,
                finished = finished,
                failedItems = batch.failedItems.map {
                    BatchFailedItem(it.cacheKey, it.name, it.error)
                }
            )
        }
        if (dirty) saveBatchesLocked(context)
        _batchState.value = summaries
    }

    private fun notifyBatchFinished(
        context: Context,
        batch: BatchRecord,
        succeeded: Int,
        failed: Int,
        cancelled: Int
    ) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            if (nm.getNotificationChannel(SubtitleGenWorker.CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        SubtitleGenWorker.CHANNEL_ID, "字幕生成",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
            val launch = context.packageManager
                .getLaunchIntentForPackage(context.packageName)
            val pi = launch?.let {
                PendingIntent.getActivity(
                    context, 0, it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val text = buildString {
                append("相册「${batch.batchName}」：成功 $succeeded · 跳过 ${batch.skipped} · 失败 $failed")
                if (cancelled > 0) append(" · 已取消 $cancelled")
            }
            val n = NotificationCompat.Builder(context, SubtitleGenWorker.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("批量字幕完成")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .apply { if (pi != null) setContentIntent(pi) }
                .build()
            nm.notify(
                SubtitleGenWorker.NOTIF_ID + 500 + (batch.batchId.hashCode() and 0xFF),
                n
            )
        }
    }

    /**
     * Record one member's terminal outcome on its batch. No-op
     * for standalone items (batchId == null and no batch claims
     * the key), so single generation behaves exactly as before.
     * The first terminal outcome wins; a retried item has its
     * outcome cleared before re-queueing, so its next terminal
     * state records normally. Caller must hold the monitor.
     */
    private fun recordBatchOutcomeLocked(
        context: Context,
        item: GenItem?,
        cacheKey: String,
        outcome: String,
        error: String? = null
    ) {
        val batches = loadBatchesLocked(context)
        if (batches.isEmpty()) return
        val batch = if (item?.batchId != null) {
            batches.firstOrNull { it.batchId == item.batchId } ?: return
        } else {
            batches.firstOrNull {
                cacheKey in it.outcomes ||
                    it.failedItems.any { f -> f.cacheKey == cacheKey }
            } ?: return
        }
        if (cacheKey in batch.outcomes) return
        batch.outcomes[cacheKey] = outcome
        if (outcome == "failed") {
            val record = BatchFailedRecord(
                cacheKey = cacheKey,
                name = item?.name ?: "",
                error = error ?: "生成失败",
                item = item
            )
            val idx = batch.failedItems.indexOfFirst { it.cacheKey == cacheKey }
            if (idx >= 0) batch.failedItems[idx] = record else batch.failedItems.add(record)
        } else {
            batch.failedItems.removeAll { it.cacheKey == cacheKey }
        }
        saveBatchesLocked(context)
    }

    /**
     * A queued item is leaving its batch (adopted or replaced by
     * another batch): drop it from the old batch's planned count
     * so the old batch can still finish. A batch left with no
     * planned members and no outcomes has nothing to report and
     * is removed. Caller must hold the monitor.
     */
    private fun transferOutLocked(context: Context, oldItem: GenItem) {
        val oldBatchId = oldItem.batchId ?: return
        val batches = loadBatchesLocked(context)
        val batch = batches.firstOrNull { it.batchId == oldBatchId } ?: return
        if (oldItem.cacheKey in batch.outcomes) return
        batch.planned = (batch.planned - 1).coerceAtLeast(batch.outcomes.size)
        if (batch.planned <= 0 && batch.outcomes.isEmpty()) {
            batches.remove(batch)
        }
        saveBatchesLocked(context)
    }

    private fun clearCancelFlagLocked(context: Context, cacheKey: String) {
        val cancelled = cancelledKeys(context)
        if (cancelled.remove(cacheKey)) {
            prefs(context).edit().putStringSet(KEY_CANCELLED, cancelled).apply()
        }
    }

    private fun enqueueWorker(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SubtitleGenWorker>()
                // Short linear backoff: a system-stopped run (LMK,
                // MARs) should resume in seconds from its checkpoint,
                // not after the default exponential delay.
                .setBackoffCriteria(
                    androidx.work.BackoffPolicy.LINEAR, 10,
                    java.util.concurrent.TimeUnit.SECONDS
                )
                .build()
        )
    }

    private fun newBatchIdLocked(context: Context): String {
        val existing = HashSet<String>()
        loadBatchesLocked(context).forEach { existing.add(it.batchId) }
        loadQueue(context).forEach { item -> item.batchId?.let { existing.add(it) } }
        var candidate = "b" + System.currentTimeMillis()
        while (candidate in existing) {
            candidate = "b" + System.currentTimeMillis() + "-" +
                kotlin.random.Random.nextInt(0x10000).toString(16)
        }
        return candidate
    }

    fun isPaused(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PAUSED, false)

    fun setPaused(context: Context, paused: Boolean) {
        prefs(context).edit().putBoolean(KEY_PAUSED, paused).apply()
        publish(context)
    }

    private fun cancelledKeys(context: Context): MutableSet<String> =
        (prefs(context).getStringSet(KEY_CANCELLED, emptySet()) ?: emptySet())
            .toMutableSet()

    fun isCancelled(context: Context, cacheKey: String): Boolean =
        cacheKey in cancelledKeys(context)

    /**
     * Enqueue, deduped strictly by cacheKey: one video may hold
     * only one queue slot. Two same-key items (e.g. re-generated
     * with another model) made the player read the queued twin
     * forever ("0% 排队中") while the worker decoded the other.
     * A same-key request replaces the queued item's settings
     * (model change drops checkpoints); an actively decoding
     * item rejects the request. Returns false if already active.
     */
    @Synchronized
    fun enqueue(context: Context, item: GenItem): Boolean {
        val queue = loadQueue(context).toMutableList()
        val activeKey = _state.value.firstOrNull { it.active }?.item?.cacheKey
        if (activeKey == item.cacheKey) return false
        val existingIdx = queue.indexOfFirst { it.cacheKey == item.cacheKey }
        if (existingIdx >= 0) {
            val old = queue[existingIdx]
            if (old.modelId == item.modelId && old.translate == item.translate) {
                return false
            }
            if (old.modelId != item.modelId) deleteCheckpoints(context, item.cacheKey)
            // A re-submit after cancel must not inherit the
            // stale cancel flag.
            clearCancelFlagLocked(context, item.cacheKey)
            // Batch membership: a plain re-submit (no batch of
            // its own) replacing a batch item keeps the old
            // membership so the batch still counts this video's
            // outcome; an item carrying a different batch
            // transfers membership out of the old batch.
            val replacement = when {
                item.batchId == null && old.batchId != null ->
                    item.copy(batchId = old.batchId, batchName = old.batchName)
                item.batchId != null && old.batchId != null &&
                    item.batchId != old.batchId -> {
                    transferOutLocked(context, old)
                    item
                }
                else -> item
            }
            queue[existingIdx] = replacement
            saveQueue(context, queue)
            publish(context)
            enqueueWorker(context)
            return true
        }
        // Clear any stale cancel flag for this key.
        clearCancelFlagLocked(context, item.cacheKey)
        queue.add(item)
        saveQueue(context, queue)
        publish(context)
        enqueueWorker(context)
        return true
    }

    /**
     * Enqueue a whole album batch under one new batchId, with
     * the same per-item dedup semantics as [enqueue] but three
     * distinguishable outcomes: newly queued (or replaced with
     * different settings) counts as queued; already queued with
     * the same settings is adopted into this batch (its stored
     * batchId/batchName are updated); currently generating is
     * skipped and does not count toward planned. When nothing
     * is planned, no batch is registered and batchId is null.
     */
    @Synchronized
    fun enqueueBatch(
        context: Context,
        items: List<GenItem>,
        batchName: String,
        skipped: Int
    ): BatchEnqueueResult {
        val batchId = newBatchIdLocked(context)
        val queue = loadQueue(context).toMutableList()
        val activeKey = _state.value.firstOrNull { it.active }?.item?.cacheKey
        var queued = 0
        var adopted = 0
        var activeSkipped = 0
        // One queue slot per video: duplicate keys in the input
        // would double-count planned, so keep the first only.
        for (raw in items.distinctBy { it.cacheKey }) {
            val item = raw.copy(batchId = batchId, batchName = batchName)
            if (activeKey == item.cacheKey) {
                activeSkipped++
                continue
            }
            val existingIdx = queue.indexOfFirst { it.cacheKey == item.cacheKey }
            if (existingIdx >= 0) {
                val old = queue[existingIdx]
                if (old.modelId == item.modelId && old.translate == item.translate) {
                    if (old.batchId != null && old.batchId != batchId) {
                        transferOutLocked(context, old)
                    }
                    queue[existingIdx] = old.copy(batchId = batchId, batchName = batchName)
                    adopted++
                } else {
                    if (old.modelId != item.modelId) {
                        deleteCheckpoints(context, item.cacheKey)
                    }
                    clearCancelFlagLocked(context, item.cacheKey)
                    if (old.batchId != null && old.batchId != batchId) {
                        transferOutLocked(context, old)
                    }
                    queue[existingIdx] = item
                    queued++
                }
            } else {
                clearCancelFlagLocked(context, item.cacheKey)
                queue.add(item)
                queued++
            }
        }
        val planned = queued + adopted
        if (planned == 0) {
            return BatchEnqueueResult(null, 0, 0, activeSkipped)
        }
        saveQueue(context, queue)
        loadBatchesLocked(context).add(
            BatchRecord(
                batchId = batchId,
                batchName = batchName,
                skipped = skipped,
                planned = planned,
                createdAt = System.currentTimeMillis(),
                notified = false
            )
        )
        saveBatchesLocked(context)
        publish(context)
        enqueueWorker(context)
        return BatchEnqueueResult(batchId, queued, adopted, activeSkipped)
    }

    /**
     * Cancel every unfinished member of a batch through the
     * normal per-item cancel path. Queued members are cancelled
     * first so the worker does not start the next batch item
     * before its cancel lands; the active member goes last. The
     * batch record stays, and its cancelled count follows the
     * members' terminal states.
     */
    @Synchronized
    fun cancelBatch(context: Context, batchId: String) {
        val activeKey = _state.value.firstOrNull { it.active }?.item?.cacheKey
        val keys = LinkedHashSet<String>()
        loadQueue(context).filter { it.batchId == batchId }
            .forEach { keys.add(it.cacheKey) }
        _state.value.filter {
            it.item.batchId == batchId && !it.done && it.error == null
        }.forEach { keys.add(it.item.cacheKey) }
        keys.sortedBy { it == activeKey }.forEach { cancel(context, it) }
        refreshBatchStateLocked(context)
    }

    /**
     * Re-queue a batch's failed members under the same batchId,
     * clearing their failed outcomes so they count as queued
     * again. Returns how many were actually re-queued (a member
     * currently generating standalone is left failed). A member
     * already back in the queue is adopted with its current
     * settings. The completion notification re-arms so the
     * batch notifies again when it next finishes.
     */
    @Synchronized
    fun retryBatchFailed(context: Context, batchId: String): Int {
        val batch = loadBatchesLocked(context)
            .firstOrNull { it.batchId == batchId } ?: return 0
        val failedKeys = batch.outcomes.filterValues { it == "failed" }.keys.toList()
        if (failedKeys.isEmpty()) return 0
        val queue = loadQueue(context).toMutableList()
        val activeKey = _state.value.firstOrNull { it.active }?.item?.cacheKey
        var retried = 0
        var queueChanged = false
        for (key in failedKeys) {
            if (activeKey == key) continue
            val existingIdx = queue.indexOfFirst { it.cacheKey == key }
            if (existingIdx >= 0) {
                val old = queue[existingIdx]
                if (old.batchId != null && old.batchId != batchId) {
                    transferOutLocked(context, old)
                }
                // A manual retry restarts the automatic-retry
                // budget from zero.
                queue[existingIdx] = old.copy(
                    batchId = batchId, batchName = batch.batchName,
                    retryCount = 0, nextRetryAtMs = 0L
                )
                queueChanged = true
            } else {
                val stored = batch.failedItems.firstOrNull { it.cacheKey == key }?.item
                    ?: continue
                clearCancelFlagLocked(context, key)
                queue.add(
                    stored.copy(
                        batchId = batchId, batchName = batch.batchName,
                        retryCount = 0, nextRetryAtMs = 0L
                    )
                )
                queueChanged = true
            }
            batch.outcomes.remove(key)
            batch.failedItems.removeAll { it.cacheKey == key }
            retried++
        }
        if (retried > 0) {
            batch.notified = false
            saveBatchesLocked(context)
            if (queueChanged) saveQueue(context, queue)
            publish(context)
            enqueueWorker(context)
        } else {
            refreshBatchStateLocked(context)
        }
        return retried
    }

    /**
     * Delete a batch record. Any still-queued members keep
     * generating as standalone items (their batch fields are
     * stripped) so no orphan batchId is left behind.
     */
    @Synchronized
    fun dismissBatch(context: Context, batchId: String) {
        val batches = loadBatchesLocked(context)
        if (batches.removeAll { it.batchId == batchId }) {
            saveBatchesLocked(context)
            val queue = loadQueue(context)
            if (queue.any { it.batchId == batchId }) {
                saveQueue(
                    context,
                    queue.map {
                        if (it.batchId == batchId) {
                            it.copy(batchId = null, batchName = null)
                        } else it
                    }
                )
            }
        }
        publish(context)
    }

    @Synchronized
    fun cancel(context: Context, cacheKey: String) {
        val cancelled = cancelledKeys(context)
        cancelled.add(cacheKey)
        prefs(context).edit().putStringSet(KEY_CANCELLED, cancelled).apply()
        // If not currently processing, drop it from the queue right away;
        // the worker removes the active one when it observes the flag.
        val active = _state.value.firstOrNull { it.active }?.item?.cacheKey
        if (active != cacheKey) {
            val queuedItem = loadQueue(context).firstOrNull { it.cacheKey == cacheKey }
            saveQueue(context, loadQueue(context).filter { it.cacheKey != cacheKey })
            deleteCheckpoints(context, cacheKey)
            // A queued item dropped here never reaches
            // markCancelled, so this is its terminal state:
            // record the batch outcome now. The active item's
            // outcome is recorded by markCancelled instead.
            if (queuedItem != null) {
                recordBatchOutcomeLocked(context, queuedItem, cacheKey, "cancelled")
            }
        } else {
            // Interrupt the native decode now: the flag alone is
            // only observed between windows, which under
            // throttling reads as "cancel does nothing".
            runCatching { WhisperJni.requestAbort() }
        }
        publish(context)
    }

    /**
     * Startup reconcile: after a force-stop or process death the
     * in-memory state is empty and the WorkManager record may be
     * gone, leaving queued items invisible and never resumed.
     * Publish the persisted queue and re-enqueue the worker when
     * items wait but no live work exists.
     */
    fun ensureWorker(context: Context) {
        publish(context)
        if (loadQueue(context).isEmpty()) return
        Thread {
            runCatching {
                val wm = WorkManager.getInstance(context)
                val infos = wm.getWorkInfosForUniqueWork(WORK_NAME).get()
                val alive = infos.any {
                    it.state == androidx.work.WorkInfo.State.ENQUEUED ||
                        it.state == androidx.work.WorkInfo.State.RUNNING ||
                        it.state == androidx.work.WorkInfo.State.BLOCKED
                }
                if (!alive) {
                    wm.enqueueUniqueWork(
                        WORK_NAME, ExistingWorkPolicy.KEEP,
                        OneTimeWorkRequestBuilder<SubtitleGenWorker>()
                            .setBackoffCriteria(
                                androidx.work.BackoffPolicy.LINEAR, 10,
                                java.util.concurrent.TimeUnit.SECONDS
                            )
                            .build()
                    )
                }
            }
        }.start()
    }

    fun stateFor(cacheKey: String): ItemState? =
        _state.value.firstOrNull { it.item.cacheKey == cacheKey }

    @Synchronized
    internal fun publish(
        context: Context,
        activeKey: String? = null,
        stage: String = "排队中",
        fraction: Float = 0f,
        error: String? = null,
        doneKey: String? = null
    ) {
        val queue = loadQueue(context)
        val paused = isPaused(context)
        val previous = _state.value.associateBy { it.item.cacheKey }
        // Finished/failed entries linger in state (not in the persisted
        // queue) so the player can react to completion and the settings
        // list can show the outcome.
        // Cap retained finished entries: without a bound, every
        // completed generation lingers in memory for the process
        // lifetime.
        val finished = _state.value.filter {
            (it.done || it.error != null) &&
                queue.none { q -> q.cacheKey == it.item.cacheKey }
        }.takeLast(20)
        val cancelled = cancelledKeys(context)
        _state.value = queue.map { item ->
            val prev = previous[item.cacheKey]
            // A publish with no activeKey (enqueue/cancel/pause
            // bookkeeping) must not clobber the running item's
            // live stage: it used to flip the active task back to
            // "排队中" until the next progress tick, making a
            // running generation look queued.
            val keepPrev = activeKey == null && prev?.active == true
            // Waiting out an automatic-retry backoff: say so (with
            // the attempt count) instead of looking queued or
            // failed. The worker clears nextRetryAtMs when the
            // retry actually starts, so this only shows while
            // the item is parked at the back of the queue.
            val retrying = item.cacheKey != activeKey &&
                item.retryCount > 0 && item.nextRetryAtMs > 0L &&
                item.cacheKey !in cancelled
            ItemState(
                item = item,
                stage = when {
                    item.cacheKey == doneKey -> "完成"
                    // Cancel tapped: say so at once instead of
                    // leaving "生成中" up until the worker next
                    // observes the flag.
                    item.cacheKey in cancelled -> "正在取消"
                    item.cacheKey == activeKey -> stage
                    retrying -> "重试中 · 第 ${item.retryCount}/$MAX_AUTO_RETRIES 次"
                    keepPrev -> prev!!.stage
                    prev?.done == true -> "完成"
                    else -> "排队中"
                },
                fraction = when {
                    item.cacheKey == doneKey -> 1f
                    item.cacheKey == activeKey -> fraction
                    retrying -> maxOf(prev?.fraction ?: 0f, resumeFraction(context, item))
                    keepPrev -> prev!!.fraction
                    prev?.done == true -> 1f
                    else -> 0f
                },
                // A parked retry is not actively generating, even
                // though its previous state was: keepPrev must not
                // resurrect it as the active item.
                active = (item.cacheKey == activeKey || keepPrev) && !retrying,
                paused = paused && (item.cacheKey == activeKey || keepPrev),
                // A retrying item is not failed: never surface the
                // transient error as a terminal one.
                error = if (retrying) null
                    else if (item.cacheKey == activeKey) error else prev?.error,
                done = item.cacheKey == doneKey || prev?.done == true,
                retrying = retrying
            )
        } + finished.filter { it.item.cacheKey != doneKey } +
            listOfNotNull(
                doneKey?.let { key ->
                    previous[key]?.copy(
                        stage = "完成", fraction = 1f, active = false, done = true
                    ) ?: loadQueue(context).firstOrNull { it.cacheKey == key }
                        ?.let { ItemState(it, "完成", 1f, done = true) }
                }
            )
        // Batch summaries derive their active/queued counts
        // from the item states just published.
        refreshBatchStateLocked(context)
    }

    /** User cancelled: drop from the queue WITHOUT marking done. */
    @Synchronized
    internal fun markCancelled(context: Context, cacheKey: String) {
        val item = loadQueue(context).firstOrNull { it.cacheKey == cacheKey }
            ?: _state.value.firstOrNull { it.item.cacheKey == cacheKey }?.item
        recordBatchOutcomeLocked(context, item, cacheKey, "cancelled")
        // Clear the persisted cancel flag too: leaving it set
        // would instantly kill a later re-enqueue of the same
        // video (the replace-existing enqueue path never
        // cleared it).
        val cancelled = cancelledKeys(context)
        if (cancelled.remove(cacheKey)) {
            prefs(context).edit().putStringSet(KEY_CANCELLED, cancelled).apply()
        }
        saveQueue(context, loadQueue(context).filter { it.cacheKey != cacheKey })
        // Also drop any lingering state entry so the UI does not
        // keep showing the cancelled item.
        _state.value = _state.value.filter { it.item.cacheKey != cacheKey }
        publish(context)
    }

    @Synchronized
    internal fun markDone(context: Context, cacheKey: String) {
        val item = loadQueue(context).firstOrNull { it.cacheKey == cacheKey }
            ?: _state.value.firstOrNull { it.item.cacheKey == cacheKey }?.item
        recordBatchOutcomeLocked(context, item, cacheKey, "done")
        // Keep the done entry visible briefly via state, drop from queue.
        saveQueue(context, loadQueue(context).filter { it.cacheKey != cacheKey })
        publish(context, doneKey = cacheKey)
    }

    @Synchronized
    internal fun failItem(context: Context, cacheKey: String, message: String) {
        val item = loadQueue(context).firstOrNull { it.cacheKey == cacheKey }
            ?: _state.value.firstOrNull { it.item.cacheKey == cacheKey }?.item
        recordBatchOutcomeLocked(context, item, cacheKey, "failed", message)
        // A failed item leaves the queue for good; its (potentially
        // hundreds of MB) WAV checkpoint must not linger forever.
        deleteCheckpoints(context, cacheKey)
        saveQueue(context, loadQueue(context).filter { it.cacheKey != cacheKey })
        _state.value = _state.value.map {
            if (it.item.cacheKey == cacheKey) {
                it.copy(active = false, error = message, stage = "失败")
            } else it
        }
        publish(context, activeKey = cacheKey, stage = "失败", error = message)
    }

    /**
     * Park [cacheKey] for an automatic retry after a transient
     * relay failure: bump the persisted retry count, stamp the
     * next due time (exponential backoff, honoring a longer
     * server Retry-After), and move the item to the back of the
     * queue so other batch members run during the wait.
     * Checkpoints (WAV + relay job id) are kept, so the retry
     * resumes the same server job. Returns the delay applied,
     * or null when the item is no longer queued.
     */
    @Synchronized
    internal fun scheduleRetry(
        context: Context,
        cacheKey: String,
        retryAfterMs: Long = 0L
    ): Long? {
        val queue = loadQueue(context).toMutableList()
        val idx = queue.indexOfFirst { it.cacheKey == cacheKey }
        if (idx < 0) return null
        val item = queue.removeAt(idx)
        val nextCount = item.retryCount + 1
        val delayMs = maxOf(retryDelayMs(nextCount), retryAfterMs)
        queue.add(
            item.copy(
                retryCount = nextCount,
                nextRetryAtMs = System.currentTimeMillis() + delayMs
            )
        )
        saveQueue(context, queue)
        publish(context)
        return delayMs
    }

    /** Mark a due retry as starting: clears its parked due time. */
    @Synchronized
    internal fun clearRetryDue(context: Context, cacheKey: String) {
        val queue = loadQueue(context)
        if (queue.none { it.cacheKey == cacheKey && it.nextRetryAtMs != 0L }) return
        saveQueue(
            context,
            queue.map {
                if (it.cacheKey == cacheKey) it.copy(nextRetryAtMs = 0L) else it
            }
        )
    }

    fun checkpointDir(context: Context): File =
        File(context.filesDir, "subgen").apply { mkdirs() }

    fun wavCheckpoint(context: Context, cacheKey: String): File =
        File(checkpointDir(context), "${hash(cacheKey)}.wav")

    fun partialCheckpoint(context: Context, cacheKey: String): File =
        File(checkpointDir(context), "${hash(cacheKey)}.partial.json")

    /** Overall fraction implied by a partial checkpoint (0.3..0.95). */
    fun resumeFraction(context: Context, item: GenItem): Float {
        val partial = partialCheckpoint(context, item.cacheKey)
        if (!partial.exists()) {
            // WAV extracted but no window finished yet: extraction
            // (30% of the bar) is done, so report that baseline
            // instead of flashing 0%.
            val wav = wavCheckpoint(context, item.cacheKey)
            return if (wav.exists() && wav.length() > 44) 0.3f else 0f
        }
        if (item.durationMs <= 0) return 0f
        val offsetMs = runCatching {
            org.json.JSONObject(partial.readText()).optLong("offsetMs", 0L)
        }.getOrDefault(0L)
        if (offsetMs <= 0) return 0f
        return (0.3f + 0.7f * (offsetMs.toFloat() / item.durationMs))
            .coerceIn(0.3f, 0.95f)
    }

    fun deleteCheckpoints(context: Context, cacheKey: String) {
        runCatching { wavCheckpoint(context, cacheKey).delete() }
        runCatching { partialCheckpoint(context, cacheKey).delete() }
    }

    private fun hash(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

class SubtitleGenActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cacheKey = intent.getStringExtra(EXTRA_CACHE_KEY) ?: return
        when (intent.action) {
            ACTION_PAUSE -> SubtitleGenQueue.setPaused(context, true)
            ACTION_RESUME -> SubtitleGenQueue.setPaused(context, false)
            ACTION_CANCEL -> SubtitleGenQueue.cancel(context, cacheKey)
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.cjy.gallery.SUBGEN_PAUSE"
        const val ACTION_RESUME = "com.cjy.gallery.SUBGEN_RESUME"
        const val ACTION_CANCEL = "com.cjy.gallery.SUBGEN_CANCEL"
        const val EXTRA_CACHE_KEY = "cache_key"
    }
}

class SubtitleGenWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    // NOTE: CoroutineWorker.onStopped() is final, so the
    // system-stop handoff lives in doWork's CancellationException
    // branch below (fresh request = reset attempt counter).

    override suspend fun doWork(): Result {
        val context = applicationContext
        // Subtitle decode needs the CPU and memory headroom:
        // cancel the analysis pass outright instead of letting it
        // retry-loop against us (its deferral retry kept waking
        // and competing for the same cores/swap). Re-enqueued
        // when the subtitle queue drains.
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(
                com.cjy.gallery.data.AnalysisWorker.UNIQUE_NAME
            )
        }
        var retryWaitAnnounced = false
        while (true) {
            val queueNow = SubtitleGenQueue.loadQueue(context)
            if (queueNow.isEmpty()) {
                runCatching {
                    com.cjy.gallery.data.AnalysisWorker.enqueueIncremental(context)
                }
                return Result.success()
            }
            // Pick the first DUE item: one parked in retry backoff
            // must not block the batch members behind it.
            val nowMs = System.currentTimeMillis()
            val item = queueNow.firstOrNull { it.nextRetryAtMs <= nowMs }
            if (item == null) {
                // Everything left is waiting out a retry backoff.
                // Sleep in short slices so a cancel or a fresh
                // enqueue is picked up within a second; the due
                // times are persisted, so a process death here
                // still resumes on schedule via ensureWorker.
                if (!retryWaitAnnounced) {
                    SubtitleGenQueue.publish(context)
                    retryWaitAnnounced = true
                }
                val waitMs = (queueNow.minOf { it.nextRetryAtMs } - nowMs)
                    .coerceIn(200L, 1_000L)
                delay(waitMs)
                continue
            }
            retryWaitAnnounced = false
            if (SubtitleGenQueue.isCancelled(context, item.cacheKey)) {
                SubtitleGenQueue.deleteCheckpoints(context, item.cacheKey)
                SubtitleGenQueue.markCancelled(context, item.cacheKey)
                continue
            }
            // A due retry starts now: unpark it so publishes show
            // live progress instead of the retry-waiting stage.
            SubtitleGenQueue.clearRetryDue(context, item.cacheKey)
            // Announce activity before any slow startup work
            // (model/storage checks, checkpoint reads): a stray
            // bookkeeping publish in this gap used to wash the
            // item back to 排队中 0% while decoding was imminent.
            SubtitleGenQueue.publish(
                context,
                activeKey = item.cacheKey,
                stage = if (item.retryCount > 0) {
                    "重试中 · 第 ${item.retryCount}/${SubtitleGenQueue.MAX_AUTO_RETRIES} 次"
                } else {
                    "正在准备"
                },
                fraction = SubtitleGenQueue.resumeFraction(context, item)
            )
            val outcome = runCatching { processItem(context, item) }
            when {
                outcome.isSuccess -> {
                    SubtitleGenQueue.deleteCheckpoints(context, item.cacheKey)
                    SubtitleGenQueue.markDone(context, item.cacheKey)
                    notifyDone(context, item)
                }
                outcome.exceptionOrNull() is CancellationException -> {
                    if (SubtitleGenQueue.isCancelled(context, item.cacheKey)) {
                        // The user cancelled: clean up and move on.
                        // Returning retry() here would resurrect the
                        // very task the user just cancelled.
                        SubtitleGenQueue.deleteCheckpoints(context, item.cacheKey)
                        SubtitleGenQueue.markCancelled(context, item.cacheKey)
                        continue
                    }
                    // WorkManager cancelled us (system stop / FGS
                    // timeout / MARs): keep checkpoints. The retry
                    // backoff grows with runAttemptCount (observed
                    // idling ~18 minutes after repeated stops), so
                    // from the second stop on, hand off to a fresh
                    // request with a reset counter instead of
                    // riding the backoff ladder.
                    if (runAttemptCount >= 2) {
                        runCatching {
                            WorkManager.getInstance(context).enqueueUniqueWork(
                                SubtitleGenQueue.WORK_NAME,
                                ExistingWorkPolicy.REPLACE,
                                OneTimeWorkRequestBuilder<SubtitleGenWorker>()
                                    .setBackoffCriteria(
                                        androidx.work.BackoffPolicy.LINEAR, 10,
                                        java.util.concurrent.TimeUnit.SECONDS
                                    )
                                    .build()
                            )
                        }
                        return Result.success()
                    }
                    return Result.retry()
                }
                outcome.exceptionOrNull() is RetryableAsrException -> {
                    // Transient relay failure (5xx / timeout /
                    // connection reset / lost job): retry with
                    // backoff instead of failing the item. The
                    // item parks at the back of the queue with a
                    // persisted due time, so the rest of the batch
                    // proceeds and a process death still resumes.
                    val err = outcome.exceptionOrNull() as RetryableAsrException
                    if (item.retryCount >= SubtitleGenQueue.MAX_AUTO_RETRIES) {
                        val msg = "自动重试 ${SubtitleGenQueue.MAX_AUTO_RETRIES} 次仍失败：" +
                            (err.message ?: "服务器暂时不可用")
                        SubtitleGenQueue.failItem(context, item.cacheKey, msg)
                        notifyFailed(context, item, msg)
                    } else {
                        val delayMs = SubtitleGenQueue.scheduleRetry(
                            context, item.cacheKey, err.retryAfterMs
                        )
                        if (delayMs == null) {
                            // Item vanished (cancelled concurrently):
                            // nothing to retry.
                            continue
                        }
                        updateProgress(
                            context, item,
                            "重试中 · 第 ${item.retryCount + 1}/" +
                                "${SubtitleGenQueue.MAX_AUTO_RETRIES} 次 · " +
                                "约 ${delayMs / 1000} 秒后",
                            lastFraction
                        )
                    }
                }
                else -> {
                    val msg = outcome.exceptionOrNull()?.message ?: "生成失败"
                    SubtitleGenQueue.failItem(context, item.cacheKey, msg)
                    notifyFailed(context, item, msg)
                }
            }
        }
    }

    private suspend fun processItem(context: Context, item: SubtitleGenQueue.GenItem) {
        val model = AsrModel.entries.firstOrNull { it.id == item.modelId }
            ?: ModelManager.selectedModel(context)
        if (!ModelManager.isDownloaded(context, model)) {
            throw IllegalStateException("字幕模型未下载，请先在设置里下载")
        }
        // Low-storage guard: WAV is ~32KB/s of audio plus working room.
        val estBytes = (item.durationMs / 1000).coerceAtLeast(60) * 32_768L + 120L * 1024 * 1024
        val usable = context.filesDir.usableSpace
        if (usable in 1 until estBytes) {
            throw IllegalStateException(
                "存储空间不足（剩余约 ${usable / 1024 / 1024}MB），清理后再试"
            )
        }

        lastNotifiedPct = -1
        lastNotifiedStage = ""
        val wavFile = SubtitleGenQueue.wavCheckpoint(context, item.cacheKey)
        if (wavFile.exists() && wavFile.length() > 44) {
            // Resume: announce the real position instead of
            // flashing back to 提取音频 0%.
            updateProgress(
                context, item, "识别字幕",
                SubtitleGenQueue.resumeFraction(context, item)
            )
        } else {
            updateProgress(context, item, "提取音频", 0f)
        }
        val partialFile = SubtitleGenQueue.partialCheckpoint(context, item.cacheKey)
        var resumeFromMs = 0L
        var initialCues: List<SubtitleCue> = emptyList()
        var resumeStage = "asr"
        var cloudJobId: String? = null
        var lockedLang: String? = null
        if (partialFile.exists()) {
            runCatching {
                val o = JSONObject(partialFile.readText())
                resumeFromMs = o.optLong("offsetMs")
                resumeStage = o.optString("stage", "asr")
                cloudJobId = o.optString("jobId").ifEmpty { null }
                lockedLang = o.optString("lang").ifEmpty { null }
                initialCues = if (o.has("cues")) {
                    SubtitleParser.cuesFromJson(o.getJSONArray("cues").toString())
                } else {
                    // Pre-2026-12-16 format: cues nested as a string.
                    SubtitleParser.cuesFromJson(o.optString("cuesJson"))
                }
            }
        }

        // Atomic checkpoint write (tmp + rename): a kill mid-write
        // must not leave a torn JSON that resets progress to zero.
        fun writePartial(offsetMs: Long, cues: List<SubtitleCue>, stage: String) {
            runCatching {
                val tmp = java.io.File(partialFile.absolutePath + ".tmp")
                tmp.writeText(
                    JSONObject()
                        .put("offsetMs", offsetMs)
                        .put("stage", stage)
                        .put("jobId", cloudJobId ?: "")
                        .put("lang", lockedLang ?: "")
                        .put("cues", SubtitleParser.cuesToJsonArray(cues))
                        .toString()
                )
                if (!tmp.renameTo(partialFile)) {
                    tmp.copyTo(partialFile, overwrite = true)
                    tmp.delete()
                }
            }
        }

        suspend fun gate() {
            while (true) {
                if (SubtitleGenQueue.isCancelled(context, item.cacheKey)) {
                    throw CancellationException("cancelled by user")
                }
                val thermal = thermalStatus(context)
                val paused = SubtitleGenQueue.isPaused(context)
                // Pause only at CRITICAL: at SEVERE the gate can
                // deadlock — background analysis/scan keeps the SoC
                // hot, the gate never opens, and generation sits at
                // 30% forever (build-65 field report).
                if (!paused && thermal < PowerManager.THERMAL_STATUS_CRITICAL) break
                val why = if (paused) "已暂停" else "设备发热，暂停中"
                updateProgress(context, item, why, lastFraction)
                delay(2_000)
            }
        }

        // Leave a resumable checkpoint from the start: if the
        // process dies during the first recognition window, the
        // next run still knows extraction finished and where to
        // resume, instead of looking stuck at 30% with no state.
        if (wavFile.exists() && !partialFile.exists()) {
            writePartial(resumeFromMs, initialCues, "asr")
        }

        // Killed during translation last time: ASR is done, the
        // partial already holds cues with per-cue translations;
        // translateCues skips finished cues, so just re-enter it.
        val cues: List<SubtitleCue> = if (resumeStage == "translate" && initialCues.isNotEmpty()) {
            initialCues
        } else {
            // Heartbeat: republish progress with elapsed time every
            // 15s so a long throttled window (or a slow server job)
            // visibly moves instead of looking stuck at one number.
            val startedAt = System.currentTimeMillis()
            val heartbeat = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.Dispatchers.Default
            ).launch {
                while (true) {
                    kotlinx.coroutines.delay(15_000)
                    val sec = (System.currentTimeMillis() - startedAt) / 1000
                    updateProgress(
                        context, item,
                        if (item.retryCount > 0) {
                            "重试中 · 第 ${item.retryCount}/" +
                                "${SubtitleGenQueue.MAX_AUTO_RETRIES} 次 · " +
                                "已用时 ${sec / 60}:${"%02d".format(sec % 60)}"
                        } else {
                            "生成中 · 已用时 ${sec / 60}:${"%02d".format(sec % 60)}"
                        },
                        lastFraction
                    )
                }
            }
            try {
                val result = Transcriber.transcribeVideo(
                    context = context,
                    uri = Uri.parse(item.uri),
                    cacheKey = item.cacheKey,
                    preExtractedWav = wavFile,
                    keepWav = true,
                    resumeFromMs = resumeFromMs,
                    initialCues = initialCues,
                    pauseGate = { gate() },
                    onChunkDone = { offsetMs, cuesSoFar ->
                        writePartial(offsetMs, cuesSoFar, "asr")
                    },
                    modelOverride = model,
                    cloudJobId = cloudJobId,
                    onCloudJob = { id ->
                        cloudJobId = id
                        writePartial(resumeFromMs, initialCues, "asr")
                    },
                    translate = item.translate,
                    isCancelled = {
                        SubtitleGenQueue.isCancelled(context, item.cacheKey)
                    },
                    initialLang = lockedLang,
                    onLangLocked = { lang ->
                        lockedLang = lang
                        writePartial(resumeFromMs, initialCues, "asr")
                    }
                ) { stage, fraction ->
                    // When translation follows, ASR owns 0..95%: never
                    // flash "完成 100%" then fall back to translating.
                    val capped = if (item.translate) minOf(fraction, 0.95f) else fraction
                    val baseStage = if (item.translate && stage == "完成") "识别字幕" else stage
                    // Keep the retry visible while a retry attempt
                    // runs, not just while it waits out the backoff.
                    val shownStage = if (item.retryCount > 0) {
                        "重试中 · 第 ${item.retryCount}/" +
                            "${SubtitleGenQueue.MAX_AUTO_RETRIES} 次 · $baseStage"
                    } else {
                        baseStage
                    }
                    lastFraction = capped
                    updateProgress(context, item, shownStage, capped)
                }
                result.getOrThrow()
            } finally {
                heartbeat.cancel()
            }
        }

        // Cloud relay already translated (NLLB/Gemini server-side):
        // skip the on-device translator. If the relay reported
        // translation failure, cues arrive untranslated and the
        // local translator below runs as the fallback.
        val cloudTranslated = model.isCloud &&
            cues.any { !it.translated.isNullOrEmpty() }
        if (item.translate && !cloudTranslated) {
            gate()
            updateProgress(context, item, "翻译字幕", 0.95f)
            var lastCheckpointCount = -1
            SubtitleTranslator.translateCues(
                context, cues,
                onProgress = { f ->
                    updateProgress(context, item, "翻译字幕", 0.95f + f * 0.04f)
                    // Checkpoint translation every ~25 cues so a
                    // kill mid-translation resumes instead of
                    // re-translating from zero.
                    val done = (f * cues.size).toInt()
                    if (done - lastCheckpointCount >= 25 || f >= 1f) {
                        lastCheckpointCount = done
                        writePartial(item.durationMs, cues, "translate")
                    }
                },
                onStage = { s -> updateProgress(context, item, s, lastFraction) }
            )
            withContext(Dispatchers.IO) {
                val cache = Transcriber.cacheFile(context, item.cacheKey, model)
                Transcriber.writeCacheAtomic(cache, SubtitleParser.cuesToJson(cues))
            }
        }

        // Feed the smart-search dialogue index right away.
        runCatching {
            val db = SearchDb(context)
            try {
                db.replaceCues(
                    item.cacheKey,
                    cues.map { Triple(it.startMs, it.endMs, it.text) },
                    cues.map { it.translated ?: "" },
                    "自动生成"
                )
            } finally {
                db.close()
            }
        }
        updateProgress(context, item, "完成", 1f)
    }

    @Volatile
    private var lastFraction: Float = 0f

    @Volatile
    private var foregroundStarted: Boolean = false

    @Volatile
    private var lastNotifiedPct: Int = -1

    @Volatile
    private var lastNotifiedStage: String = ""

    private fun thermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.currentThermalStatus
    }

    private fun updateProgress(
        context: Context,
        item: SubtitleGenQueue.GenItem,
        stage: String,
        fraction: Float
    ) {
        SubtitleGenQueue.publish(context, item.cacheKey, stage, fraction)
        val pct = (fraction * 100).toInt().coerceIn(0, 100)
        // setForegroundAsync only reliably posts the first notification;
        // later calls are dropped on some OEM builds (Samsung), leaving
        // the shade stuck at 0%. Establish the foreground service once,
        // then refresh the same notification id directly.
        if (!foregroundStarted) {
            foregroundStarted = true
            lastNotifiedPct = pct
            lastNotifiedStage = stage
            runCatching { setForegroundAsync(foregroundInfo(context, item, stage, fraction)) }
            return
        }
        if (pct == lastNotifiedPct && stage == lastNotifiedStage) return
        lastNotifiedPct = pct
        lastNotifiedStage = stage
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(context, item, stage, fraction))
        }
    }

    private fun buildNotification(
        context: Context,
        item: SubtitleGenQueue.GenItem,
        stage: String,
        fraction: Float
    ): Notification {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "字幕生成", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pct = (fraction * 100).toInt().coerceIn(0, 100)
        val paused = SubtitleGenQueue.isPaused(context)
        fun actionIntent(action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, code,
                Intent(context, SubtitleGenActionReceiver::class.java).apply {
                    this.action = action
                    putExtra(SubtitleGenActionReceiver.EXTRA_CACHE_KEY, item.cacheKey)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("生成字幕：${item.name}")
            .setContentText("$stage · $pct%（后台生成中，可继续看视频）")
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                0, if (paused) "继续" else "暂停",
                actionIntent(
                    if (paused) SubtitleGenActionReceiver.ACTION_RESUME
                    else SubtitleGenActionReceiver.ACTION_PAUSE,
                    item.cacheKey.hashCode() * 3
                )
            )
            .addAction(
                0, "取消",
                actionIntent(
                    SubtitleGenActionReceiver.ACTION_CANCEL,
                    item.cacheKey.hashCode() * 3 + 1
                )
            )
            .build()
    }

    private fun foregroundInfo(
        context: Context,
        item: SubtitleGenQueue.GenItem,
        stage: String,
        fraction: Float
    ): ForegroundInfo {
        val notification = buildNotification(context, item, stage, fraction)
        return if (Build.VERSION.SDK_INT >= 34) {
            ForegroundInfo(
                NOTIF_ID, notification,
                if (android.os.Build.VERSION.SDK_INT >= 35) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                }
            )
        } else {
            ForegroundInfo(NOTIF_ID, notification)
        }
    }

    private fun notifyDone(context: Context, item: SubtitleGenQueue.GenItem) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "字幕生成", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pi = launch?.let {
            PendingIntent.getActivity(
                context, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("字幕已生成")
            .setContentText(item.name)
            .setAutoCancel(true)
            .apply { if (pi != null) setContentIntent(pi) }
            .build()
        nm.notify(NOTIF_ID + 1 + (item.cacheKey.hashCode() and 0xFF), n)
    }

    private fun notifyFailed(
        context: Context,
        item: SubtitleGenQueue.GenItem,
        message: String
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "字幕生成", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("字幕生成失败")
            .setContentText("${item.name}：$message")
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID + 1 + (item.cacheKey.hashCode() and 0xFF), n)
    }

    companion object {
        const val CHANNEL_ID = "subtitle_gen"
        const val NOTIF_ID = 7300
    }
}
