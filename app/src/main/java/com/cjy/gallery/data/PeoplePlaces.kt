package com.cjy.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Geocoder
import androidx.exifinterface.media.ExifInterface
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * 人物 / 地点 / 场景分组：全部本地计算，照片与人脸数据不离开设备。
 *
 * Pipeline (background, incremental — see [PeoplePlacesWorker]):
 *  - Faces: ML Kit Face Detection finds faces; a small TFLite
 *    FaceNet model (downloaded once into filesDir, MIT-licensed
 *    weights) turns each face crop into a 128-d embedding.
 *    Incremental cosine-similarity clustering groups embeddings
 *    into people. The threshold is deliberately conservative so
 *    two different people are not merged by accident; the user
 *    can merge/rename/remove from the UI.
 *  - Places: EXIF GPS clustered on a ~500 m grid; names come
 *    from the platform Geocoder when it answers, otherwise a
 *    coordinate shorthand is shown (fully offline-safe).
 *  - Scenes: ML Kit Image Labeling tags mapped to Chinese scene
 *    albums （美食/风景/宠物/文档/建筑/交通/夜景 + high-frequency
 *    fallback labels).
 *
 * Everything persists in filesDir/people-places.json keyed by
 * MediaItem.cacheKey, so the Albums tab renders instantly from
 * the last pass while the worker refreshes in the background.
 */
object PeoplePlaces {

    // ---- Public snapshot types (UI-facing) ----

    /** Normalized face box (0..1 of the upright photo) for cover crops. */
    data class FaceRef(
        val photoKey: String,
        val x: Float, val y: Float, val w: Float, val h: Float
    )

    data class PersonGroup(
        val id: Int,
        val name: String,
        val items: List<MediaItem>,
        val coverItem: MediaItem?,
        val coverFace: FaceRef?
    ) {
        val displayName: String get() = name.ifBlank { "人物 $id" }
    }

    data class PlaceGroup(
        val id: String,
        val name: String,
        val items: List<MediaItem>,
        val lat: Double,
        val lng: Double
    )

    data class SceneGroup(
        val key: String,
        val name: String,
        val items: List<MediaItem>
    )

    data class Snapshot(
        val persons: List<PersonGroup>,
        val places: List<PlaceGroup>,
        val scenes: List<SceneGroup>,
        val analyzedCount: Int,
        val totalCount: Int
    ) {
        val isEmpty: Boolean
            get() = persons.isEmpty() && places.isEmpty() && scenes.isEmpty()
    }

    data class Summary(
        val peopleCount: Int,
        val placeCount: Int,
        val sceneCount: Int,
        val peopleCoverKey: String?,
        val placeCoverKey: String?,
        val sceneCoverKey: String?
    )

    data class State(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val stage: String = ""
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    // ---- Preferences ----

    private fun prefs(context: Context) =
        context.getSharedPreferences("people_places", Context.MODE_PRIVATE)

    /** 人物识别开关（设置 → 人物与地点）. Default on. */
    fun peopleEnabled(context: Context): Boolean =
        prefs(context).getBoolean("people_enabled", true)

    fun setPeopleEnabled(context: Context, v: Boolean) {
        prefs(context).edit().putBoolean("people_enabled", v).apply()
        if (v) {
            PeoplePlacesWorker.enqueueIncremental(context)
        } else {
            PeoplePlacesWorker.cancel(context)
        }
    }

    // ---- Store model ----

    private class FaceRec(
        var x: Float, var y: Float, var w: Float, var h: Float,
        var quality: Float,
        var embedding: FloatArray,
        var personId: Int = -1,
        var locked: Boolean = false // user removed it: never auto-assign again
    )

    private class PhotoRec(
        var hash: String = "",
        var stages: Int = 0, // bit0 gps, bit1 labels, bit2 faces
        var lat: Double = Double.NaN,
        var lng: Double = Double.NaN,
        var placeId: String = "",
        var labels: List<Pair<String, Float>> = emptyList(),
        var faces: MutableList<FaceRec> = mutableListOf()
    )

    private class Store {
        val photos = LinkedHashMap<String, PhotoRec>()
        val personNames = HashMap<Int, String>()
        val placeNames = HashMap<String, String>()
        var nextPersonId: Int = 1
    }

    private val storeMutex = Mutex()

    private fun storeFile(context: Context): File =
        File(context.filesDir, "people-places.json")

    private fun modelFile(context: Context): File =
        File(File(context.filesDir, "models"), "facenet.tflite")

    fun modelReady(context: Context): Boolean =
        modelFile(context).let { it.exists() && it.length() > 1_000_000 }

    private fun loadStore(context: Context): Store {
        val store = Store()
        val f = storeFile(context)
        if (!f.exists()) return store
        runCatching {
            val root = JSONObject(f.readText())
            store.nextPersonId = root.optInt("nextPersonId", 1).coerceAtLeast(1)
            val photos = root.optJSONObject("photos") ?: JSONObject()
            val keys = photos.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val o = photos.optJSONObject(key) ?: continue
                val rec = PhotoRec(
                    hash = o.optString("hash"),
                    stages = o.optInt("stages"),
                    lat = o.optDouble("lat", Double.NaN),
                    lng = o.optDouble("lng", Double.NaN),
                    placeId = o.optString("placeId")
                )
                val labels = o.optJSONArray("labels")
                if (labels != null) {
                    rec.labels = buildList {
                        for (i in 0 until labels.length()) {
                            val lo = labels.optJSONObject(i) ?: continue
                            add(lo.optString("t") to lo.optDouble("c").toFloat())
                        }
                    }
                }
                val faces = o.optJSONArray("faces")
                if (faces != null) {
                    for (i in 0 until faces.length()) {
                        val fo = faces.optJSONObject(i) ?: continue
                        val embArr = fo.optJSONArray("emb") ?: continue
                        val emb = FloatArray(embArr.length()) {
                            embArr.optDouble(it).toFloat()
                        }
                        if (emb.isEmpty()) continue
                        rec.faces += FaceRec(
                            x = fo.optDouble("x").toFloat(),
                            y = fo.optDouble("y").toFloat(),
                            w = fo.optDouble("w").toFloat(),
                            h = fo.optDouble("h").toFloat(),
                            quality = fo.optDouble("q").toFloat(),
                            embedding = emb,
                            personId = fo.optInt("pid", -1),
                            locked = fo.optBoolean("lock", false)
                        )
                    }
                }
                store.photos[key] = rec
            }
            val names = root.optJSONObject("personNames")
            if (names != null) {
                val nk = names.keys()
                while (nk.hasNext()) {
                    val k = nk.next()
                    k.toIntOrNull()?.let { store.personNames[it] = names.optString(k) }
                }
            }
            val places = root.optJSONObject("placeNames")
            if (places != null) {
                val pk = places.keys()
                while (pk.hasNext()) {
                    val k = pk.next()
                    store.placeNames[k] = places.optString(k)
                }
            }
        }
        return store
    }

    private fun saveStore(context: Context, store: Store) {
        runCatching {
            val root = JSONObject()
            root.put("version", 1)
            root.put("nextPersonId", store.nextPersonId)
            val photos = JSONObject()
            for ((key, rec) in store.photos) {
                val o = JSONObject()
                o.put("hash", rec.hash)
                o.put("stages", rec.stages)
                if (!rec.lat.isNaN()) o.put("lat", rec.lat)
                if (!rec.lng.isNaN()) o.put("lng", rec.lng)
                if (rec.placeId.isNotEmpty()) o.put("placeId", rec.placeId)
                o.put("labels", JSONArray().apply {
                    rec.labels.forEach { (t, c) ->
                        put(JSONObject().put("t", t).put("c", c.toDouble()))
                    }
                })
                o.put("faces", JSONArray().apply {
                    rec.faces.forEach { f ->
                        put(
                            JSONObject()
                                .put("x", f.x.toDouble()).put("y", f.y.toDouble())
                                .put("w", f.w.toDouble()).put("h", f.h.toDouble())
                                .put("q", f.quality.toDouble())
                                .put("pid", f.personId).put("lock", f.locked)
                                .put("emb", JSONArray().apply {
                                    f.embedding.forEach { v ->
                                        // 4 decimals keeps the file compact;
                                        // cosine impact is negligible.
                                        put((v * 10000).toInt() / 10000.0)
                                    }
                                })
                        )
                    }
                })
                photos.put(key, o)
            }
            root.put("photos", photos)
            root.put("personNames", JSONObject().apply {
                store.personNames.forEach { (id, name) -> put(id.toString(), name) }
            })
            root.put("placeNames", JSONObject().apply {
                store.placeNames.forEach { (id, name) -> put(id, name) }
            })
            // Write-then-rename so a killed process never leaves a
            // half-written store behind.
            val tmp = File(context.filesDir, "people-places.json.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(storeFile(context))
        }
    }

    // ---- Snapshot building ----

    suspend fun loadSnapshot(context: Context, items: List<MediaItem>): Snapshot =
        withContext(Dispatchers.IO) {
            val store = storeMutex.withLock { loadStore(context) }
            buildSnapshot(store, items)
        }

    suspend fun summary(context: Context, items: List<MediaItem>): Summary {
        val snap = loadSnapshot(context, items)
        return Summary(
            peopleCount = snap.persons.size,
            placeCount = snap.places.size,
            sceneCount = snap.scenes.size,
            peopleCoverKey = snap.persons.firstOrNull()?.coverItem?.cacheKey,
            placeCoverKey = snap.places.firstOrNull()?.items?.firstOrNull()?.cacheKey,
            sceneCoverKey = snap.scenes.firstOrNull()?.items?.firstOrNull()?.cacheKey
        )
    }

    private fun buildSnapshot(store: Store, items: List<MediaItem>): Snapshot {
        val byKey = items.associateBy { it.cacheKey }
        val photos = items.filter { !it.isVideo && !it.isTrashed }

        // Persons: group faces by personId, resolve to live items.
        val personFaces = HashMap<Int, MutableList<Pair<String, FaceRec>>>()
        for ((key, rec) in store.photos) {
            if (key !in byKey) continue
            for (face in rec.faces) {
                if (face.personId < 0) continue
                personFaces.getOrPut(face.personId) { mutableListOf() } += key to face
            }
        }
        val persons = personFaces.entries.map { (pid, faces) ->
            val personItems = faces.map { it.first }.distinct()
                .mapNotNull { byKey[it] }
                .sortedByDescending { it.displayDateMs }
            val best = faces.maxByOrNull { it.second.quality }
            PersonGroup(
                id = pid,
                name = store.personNames[pid] ?: "",
                items = personItems,
                coverItem = best?.let { byKey[it.first] },
                coverFace = best?.let { (key, f) -> FaceRef(key, f.x, f.y, f.w, f.h) }
            )
        }.filter { it.items.isNotEmpty() }
            .sortedWith(
                compareByDescending<PersonGroup> { it.items.size }
                    .thenBy { it.displayName }
            )

        // Places: group by grid id; name from cache or coordinates.
        val placePhotos = HashMap<String, MutableList<Pair<MediaItem, PhotoRec>>>()
        for (item in photos) {
            val rec = store.photos[item.cacheKey] ?: continue
            if (rec.placeId.isEmpty()) continue
            placePhotos.getOrPut(rec.placeId) { mutableListOf() } += item to rec
        }
        val places = placePhotos.entries.map { (pid, members) ->
            val lat = members.map { it.second.lat }.average()
            val lng = members.map { it.second.lng }.average()
            PlaceGroup(
                id = pid,
                name = store.placeNames[pid]?.takeIf { it.isNotBlank() }
                    ?: coordLabel(lat, lng),
                items = members.map { it.first }
                    .sortedByDescending { it.displayDateMs },
                lat = lat, lng = lng
            )
        }.sortedByDescending { it.items.size }

        // Scenes: category membership by mapped labels.
        val scenePhotos = LinkedHashMap<String, MutableList<MediaItem>>()
        val labelFreq = HashMap<String, Int>()
        for (item in photos) {
            val rec = store.photos[item.cacheKey] ?: continue
            val cats = HashSet<String>()
            for ((text, conf) in rec.labels) {
                if (conf >= SCENE_CONFIDENCE) {
                    sceneCategoryOf(text)?.let { cats += it }
                    if (text !in EXCLUDED_LABELS) {
                        labelFreq[text] = (labelFreq[text] ?: 0) + 1
                    }
                }
            }
            for (cat in cats) scenePhotos.getOrPut(cat) { mutableListOf() } += item
        }
        val scenes = mutableListOf<SceneGroup>()
        for ((cat, members) in scenePhotos) {
            if (members.size < 2) continue
            scenes += SceneGroup(
                key = "cat:$cat", name = cat,
                items = members.sortedByDescending { it.displayDateMs }
            )
        }
        // High-frequency unmapped labels become their own scene.
        val mappedLabels = SCENE_CATEGORIES.values.flatten().toSet()
        for ((label, freq) in labelFreq) {
            if (freq < 5 || label in mappedLabels) continue
            val members = photos.filter { item ->
                store.photos[item.cacheKey]?.labels?.any {
                    it.first == label && it.second >= SCENE_CONFIDENCE
                } == true
            }
            if (members.size < 5) continue
            scenes += SceneGroup(
                key = "label:$label",
                name = LABEL_ZH[label] ?: label,
                items = members.sortedByDescending { it.displayDateMs }
            )
        }
        scenes.sortByDescending { it.items.size }

        val analyzed = photos.count { item ->
            val rec = store.photos[item.cacheKey]
            rec != null && rec.hash == hashOf(item)
        }
        return Snapshot(persons, places, scenes, analyzed, photos.size)
    }

    private fun coordLabel(lat: Double, lng: Double): String =
        String.format(Locale.US, "%.3f°, %.3f°", lat, lng)

    private fun hashOf(item: MediaItem): String =
        "${item.id}|${item.sizeBytes}|${item.dateAddedSec}"

    // ---- User edits (rename / merge / remove / clear) ----

    suspend fun renamePerson(context: Context, personId: Int, name: String) {
        storeMutex.withLock {
            val store = loadStore(context)
            if (name.isBlank()) store.personNames.remove(personId)
            else store.personNames[personId] = name.trim()
            saveStore(context, store)
        }
    }

    /** Merge [fromId] into [intoId]; the source person disappears. */
    suspend fun mergePersons(context: Context, fromId: Int, intoId: Int) {
        if (fromId == intoId) return
        storeMutex.withLock {
            val store = loadStore(context)
            for (rec in store.photos.values) {
                for (face in rec.faces) {
                    if (face.personId == fromId) face.personId = intoId
                }
            }
            // Keep the target's name; fall back to the source name
            // when the target was never named.
            if (store.personNames[intoId].isNullOrBlank()) {
                store.personNames[fromId]?.let { store.personNames[intoId] = it }
            }
            store.personNames.remove(fromId)
            saveStore(context, store)
        }
        // 自动添加相册里对源簇的引用跟随到目标簇。
        GalleryPrefs.remapAutoPerson(context, fromId, intoId)
    }

    /**
     * Remove one photo from a person. The face is locked so later
     * incremental passes never auto-assign it back.
     */
    suspend fun removePhotoFromPerson(
        context: Context, personId: Int, photoKey: String
    ) {
        storeMutex.withLock {
            val store = loadStore(context)
            val rec = store.photos[photoKey] ?: return@withLock
            var changed = false
            for (face in rec.faces) {
                if (face.personId == personId) {
                    face.personId = -1
                    face.locked = true
                    changed = true
                }
            }
            if (changed) {
                val stillHas = store.photos.values.any { r ->
                    r.faces.any { it.personId == personId }
                }
                if (!stillHas) store.personNames.remove(personId)
                saveStore(context, store)
            }
        }
    }

    /** 清除人物数据： drop every face embedding and person name. */
    suspend fun clearPeopleData(context: Context) {
        storeMutex.withLock {
            val store = loadStore(context)
            for (rec in store.photos.values) {
                rec.faces.clear()
                rec.stages = rec.stages and STAGE_FACES.inv()
            }
            store.personNames.clear()
            saveStore(context, store)
        }
    }

    // ---- Analysis pass (called by the worker) ----

    internal suspend fun runPass(context: Context) {
        if (_state.value.running) return
        _state.value = State(running = true, stage = "加载媒体库")
        try {
            val items = MediaRepository.loadMedia(context)
                .filter { !it.isTrashed && !it.isVideo }
            val peopleOn = peopleEnabled(context)
            val store = storeMutex.withLock { loadStore(context) }

            // Face embedder: download the model once if needed.
            var embedder: FaceEmbedder? = null
            if (peopleOn) {
                if (!modelReady(context)) {
                    _state.value = _state.value.copy(stage = "下载人脸模型")
                    downloadModel(context)
                }
                if (modelReady(context)) {
                    embedder = runCatching { FaceEmbedder(modelFile(context)) }
                        .getOrNull()
                }
            }

            val detector = if (peopleOn && embedder != null) {
                FaceDetection.getClient(
                    FaceDetectorOptions.Builder()
                        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                        .setMinFaceSize(0.06f)
                        .build()
                )
            } else null
            val labeler = ImageLabeling.getClient(
                ImageLabelerOptions.Builder()
                    .setConfidenceThreshold(LABEL_THRESHOLD).build()
            )

            // Cluster state rebuilt from stored faces so incremental
            // assignment continues where the last pass left off.
            val clusters = HashMap<Int, Cluster>()
            for (rec in store.photos.values) {
                for (face in rec.faces) {
                    if (face.personId >= 0) {
                        clusters.getOrPut(face.personId) { Cluster() }
                            .add(face.embedding, face.quality)
                    }
                }
            }

            val todo = items.filter { item ->
                val rec = store.photos[item.cacheKey]
                rec == null || rec.hash != hashOf(item) ||
                    (peopleOn && embedder != null && (rec.stages and STAGE_FACES) == 0)
            }
            _state.value = _state.value.copy(total = todo.size, stage = "分析照片")
            try {
                todo.forEachIndexed { i, item ->
                    currentCoroutineContext().ensureActive()
                    if (i % 20 == 0) ThermalGate.yieldIfHot(context)
                    _state.value = _state.value.copy(done = i)
                    val key = item.cacheKey
                    val hash = hashOf(item)
                    val existing = store.photos[key]
                    val rec = if (existing != null && existing.hash == hash) {
                        existing
                    } else {
                        PhotoRec(hash = hash).also { store.photos[key] = it }
                    }
                    val needBitmap = (rec.stages and STAGE_LABELS) == 0 ||
                        (peopleOn && embedder != null && (rec.stages and STAGE_FACES) == 0)
                    val bmp = if (needBitmap) loadBitmap(context, item) else null
                    try {
                        if ((rec.stages and STAGE_GPS) == 0) {
                            readGps(context, item)?.let { (lat, lng) ->
                                rec.lat = lat
                                rec.lng = lng
                                rec.placeId = placeIdOf(lat, lng)
                            }
                            rec.stages = rec.stages or STAGE_GPS
                        }
                        if (bmp != null && (rec.stages and STAGE_LABELS) == 0) {
                            rec.labels = runCatching {
                                labeler.process(InputImage.fromBitmap(bmp, 0)).awaitMl()
                                    .map { it.text to it.confidence }
                                    .sortedByDescending { it.second }
                                    .take(6)
                            }.getOrDefault(emptyList())
                            rec.stages = rec.stages or STAGE_LABELS
                        }
                        if (bmp != null && detector != null && embedder != null &&
                            (rec.stages and STAGE_FACES) == 0
                        ) {
                            rec.faces = detectFaces(detector, embedder, bmp)
                                .toMutableList()
                            for (face in rec.faces) {
                                assignCluster(store, clusters, face)
                            }
                            rec.stages = rec.stages or STAGE_FACES
                        }
                    } finally {
                        bmp?.recycle()
                    }
                    if (i % 25 == 24) {
                        storeMutex.withLock { saveStore(context, store) }
                    }
                }
                _state.value = _state.value.copy(done = todo.size, stage = "解析地点名称")
                geocodeNewPlaces(context, store)
                // Prune records for media that no longer exists.
                val liveKeys = items.map { it.cacheKey }.toHashSet()
                store.photos.keys.retainAll(liveKeys)
                val livePersons = HashSet<Int>()
                for (rec in store.photos.values) {
                    for (face in rec.faces) {
                        if (face.personId >= 0) livePersons += face.personId
                    }
                }
                store.personNames.keys.retainAll(livePersons)
                // A rename/merge done in the UI during this pass
                // must win over this pass's in-memory copy.
                storeMutex.withLock {
                    val disk = loadStore(context)
                    for ((pid, name) in disk.personNames) {
                        if (pid in livePersons) store.personNames[pid] = name
                    }
                    for ((pid, name) in disk.placeNames) {
                        store.placeNames.putIfAbsent(pid, name)
                    }
                    saveStore(context, store)
                }
            } finally {
                detector?.close()
                labeler.close()
                embedder?.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Best-effort: partial progress is already persisted.
        } finally {
            _state.value = State()
        }
    }

    private class Cluster {
        private var sum: FloatArray? = null
        var count: Int = 0
            private set

        fun add(embedding: FloatArray, quality: Float) {
            // Only reasonably clear faces move the centroid, so a
            // blurry outlier cannot drag a person cluster away.
            if (quality < 0.35f && count > 0) return
            val s = sum
            if (s == null) {
                sum = embedding.copyOf()
            } else {
                for (i in s.indices) s[i] += embedding[i]
            }
            count++
        }

        fun centroid(): FloatArray? {
            val s = sum ?: return null
            if (count == 0) return null
            val out = FloatArray(s.size) { s[it] / count }
            normalize(out)
            return out
        }
    }

    private fun assignCluster(
        store: Store, clusters: HashMap<Int, Cluster>, face: FaceRec
    ) {
        if (face.locked) return
        var bestId = -1
        var bestSim = -1f
        for ((pid, cluster) in clusters) {
            val c = cluster.centroid() ?: continue
            val sim = cosine(face.embedding, c)
            if (sim > bestSim) {
                bestSim = sim
                bestId = pid
            }
        }
        if (bestId >= 0 && bestSim >= CLUSTER_THRESHOLD) {
            face.personId = bestId
            clusters[bestId]?.add(face.embedding, face.quality)
        } else {
            val pid = store.nextPersonId++
            face.personId = pid
            clusters[pid] = Cluster().also { it.add(face.embedding, face.quality) }
        }
    }

    private suspend fun detectFaces(
        detector: com.google.mlkit.vision.face.FaceDetector,
        embedder: FaceEmbedder,
        bmp: Bitmap
    ): List<FaceRec> {
        val faces = runCatching {
            detector.process(InputImage.fromBitmap(bmp, 0)).awaitMl()
        }.getOrDefault(emptyList())
        if (faces.isEmpty()) return emptyList()
        val out = mutableListOf<FaceRec>()
        for (face in faces) {
            val box = face.boundingBox
            val wFrac = box.width().toFloat() / bmp.width
            if (wFrac < 0.05f) continue
            if (abs(face.headEulerAngleY) > 45f) continue
            val embedding = embedder.embed(bmp, box) ?: continue
            val frontal = 1f - (abs(face.headEulerAngleY) / 60f).coerceIn(0f, 1f)
            val sizeScore = (wFrac / 0.25f).coerceIn(0f, 1f)
            out += FaceRec(
                x = (box.left.toFloat() / bmp.width).coerceIn(0f, 1f),
                y = (box.top.toFloat() / bmp.height).coerceIn(0f, 1f),
                w = (box.width().toFloat() / bmp.width).coerceIn(0f, 1f),
                h = (box.height().toFloat() / bmp.height).coerceIn(0f, 1f),
                quality = 0.5f * sizeScore + 0.5f * frontal,
                embedding = embedding
            )
        }
        return out
    }

    private fun readGps(context: Context, item: MediaItem): Pair<Double, Double>? =
        runCatching {
            context.contentResolver.openInputStream(item.uri)?.use { input ->
                val latLong = ExifInterface(input).getLatLong()
                if (latLong != null && latLong.size >= 2) {
                    latLong[0] to latLong[1]
                } else null
            }
        }.getOrNull()

    /** ~500 m grid: 0.0045° latitude ≈ 500 m; longitude scaled likewise. */
    private fun placeIdOf(lat: Double, lng: Double): String {
        val latIdx = floor(lat / 0.0045).toLong()
        val lngIdx = floor(lng / 0.0056).toLong()
        return "g_${latIdx}_$lngIdx"
    }

    private fun geocodeNewPlaces(context: Context, store: Store) {
        val missing = LinkedHashMap<String, Pair<Double, Double>>()
        for (rec in store.photos.values) {
            if (rec.placeId.isEmpty() || rec.lat.isNaN()) continue
            if (store.placeNames[rec.placeId].isNullOrBlank() &&
                rec.placeId !in missing
            ) {
                missing[rec.placeId] = rec.lat to rec.lng
            }
        }
        if (missing.isEmpty()) return
        val geocoder = runCatching { Geocoder(context, Locale.CHINA) }.getOrNull()
            ?: return
        // Cap per pass: geocoding can be slow/network-backed on
        // some devices; the rest resolve on later passes and the
        // coordinate label covers the gap meanwhile.
        for ((pid, coords) in missing.entries.take(10)) {
            val name = runCatching {
                @Suppress("DEPRECATION")
                val results = geocoder.getFromLocation(coords.first, coords.second, 1)
                val addr = results?.firstOrNull()
                if (addr == null) null else buildString {
                    val city = addr.locality ?: addr.subAdminArea ?: addr.adminArea
                    val area = addr.subLocality ?: addr.thoroughfare ?: addr.featureName
                    if (!city.isNullOrBlank()) append(city)
                    if (!area.isNullOrBlank() && area != city) {
                        if (isNotEmpty()) append(" · ")
                        append(area)
                    }
                }.takeIf { it.isNotBlank() }
            }.getOrNull()
            if (!name.isNullOrBlank()) store.placeNames[pid] = name
        }
    }

    // ---- Face model ----

    /**
     * TFLite FaceNet embedder. Input size is read from the model
     * itself (112 or 160 both work); output is L2-normalized.
     * Weights: FaceNet (160x160 -> 128-d) converted to TFLite,
     * from the Apache-2.0-licensed FaceRecognition_With_FaceNet_
     * Android project (verified 2026-12-19). Downloaded once,
     * then fully local.
     */
    private class FaceEmbedder(model: File) {
        private val interpreter = Interpreter(
            model, Interpreter.Options().setNumThreads(4)
        )
        private val inputSize: Int =
            interpreter.getInputTensor(0).shape().getOrNull(1) ?: 160
        private val outputSize: Int =
            interpreter.getOutputTensor(0).shape().getOrNull(1) ?: 128

        fun embed(bmp: Bitmap, box: android.graphics.Rect): FloatArray? {
            return runCatching {
                // 20% margin around the detected box: embeddings
                // are far more stable with a little context.
                val mx = (box.width() * 0.2f).toInt()
                val my = (box.height() * 0.2f).toInt()
                val left = (box.left - mx).coerceIn(0, bmp.width - 1)
                val top = (box.top - my).coerceIn(0, bmp.height - 1)
                val width = (box.width() + 2 * mx).coerceAtMost(bmp.width - left)
                val height = (box.height() + 2 * my).coerceAtMost(bmp.height - top)
                if (width <= 0 || height <= 0) return@runCatching null
                val crop = Bitmap.createBitmap(bmp, left, top, width, height)
                val scaled = Bitmap.createScaledBitmap(crop, inputSize, inputSize, true)
                if (scaled !== crop) crop.recycle()
                val buffer = ByteBuffer.allocateDirect(
                    4 * inputSize * inputSize * 3
                ).order(ByteOrder.nativeOrder())
                val pixels = IntArray(inputSize * inputSize)
                scaled.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
                scaled.recycle()
                for (p in pixels) {
                    buffer.putFloat(((p shr 16) and 0xFF) / 128f - 1f)
                    buffer.putFloat(((p shr 8) and 0xFF) / 128f - 1f)
                    buffer.putFloat((p and 0xFF) / 128f - 1f)
                }
                buffer.rewind()
                val output = Array(1) { FloatArray(outputSize) }
                interpreter.run(buffer, output)
                val emb = output[0]
                normalize(emb)
                emb
            }.getOrNull()
        }

        fun close() = runCatching { interpreter.close() }
    }

    private fun downloadModel(context: Context) {
        val target = modelFile(context)
        runCatching {
            target.parentFile?.mkdirs()
            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder().url(MODEL_URL).build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching
                val body = resp.body ?: return@runCatching
                val tmp = File(target.parentFile, "facenet.tflite.part")
                body.byteStream().use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                if (tmp.length() > 1_000_000) {
                    tmp.renameTo(target)
                } else {
                    tmp.delete()
                }
            }
        }
    }

    // ---- Helpers ----

    private suspend fun <T> Task<T>.awaitMl(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result -> if (cont.isActive) cont.resume(result) }
        addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
        addOnCanceledListener { cont.cancel() }
    }

    private fun loadBitmap(context: Context, item: MediaItem): Bitmap? =
        runCatching {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
            val maxDim = maxOf(options.outWidth, options.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1024) sample *= 2
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOptions)
            }
            raw?.let { MediaOps.applyExifOrientation(context, item.uri, it) }
        }.getOrNull()

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        val n = minOf(a.size, b.size)
        for (i in 0 until n) dot += a[i] * b[i]
        return dot // inputs are L2-normalized
    }

    private fun normalize(v: FloatArray) {
        var sum = 0f
        for (x in v) sum += x * x
        val norm = sqrt(sum)
        if (norm > 1e-6f) {
            for (i in v.indices) v[i] /= norm
        }
    }

    // ---- Scene label mapping ----

    private fun sceneCategoryOf(label: String): String? =
        LABEL_TO_CATEGORY[label]

    private const val STAGE_GPS = 1
    private const val STAGE_LABELS = 2
    private const val STAGE_FACES = 4

    /** ML Kit labeler confidence floor (matches SmartIndexer). */
    private const val LABEL_THRESHOLD = 0.6f

    /** A photo joins a scene album at this label confidence. */
    private const val SCENE_CONFIDENCE = 0.7f

    /**
     * Cosine threshold for assigning a face to an existing person.
     * FaceNet same-person pairs typically score well above this;
     * 0.62 keeps false merges rare while still grouping the same
     * face across lighting/pose changes. Users can merge splits.
     */
    private const val CLUSTER_THRESHOLD = 0.62f

    private const val MODEL_URL =
        "https://github.com/shubham0204/FaceRecognition_With_FaceNet_Android" +
            "/raw/master/app/src/main/assets/facenet.tflite"

    private val SCENE_CATEGORIES: Map<String, Set<String>> = mapOf(
        "美食" to setOf(
            "Food", "Cuisine", "Dish", "Meal", "Fruit", "Vegetable",
            "Dessert", "Bakery", "Drink", "Coffee", "Tea", "Cake",
            "Pizza", "Bread", "Seafood", "Meat", "Snack", "Breakfast"
        ),
        "风景" to setOf(
            "Sky", "Mountain", "Beach", "Sea", "Ocean", "Landscape",
            "Nature", "Sunset", "Sunrise", "Water", "Lake", "River",
            "Tree", "Flower", "Forest", "Snow", "Cloud", "Grass",
            "Garden", "Plant", "Island", "Waterfall"
        ),
        "宠物" to setOf(
            "Dog", "Cat", "Pet", "Animal", "Bird", "Fish", "Horse",
            "Rabbit", "Puppy", "Kitten"
        ),
        "文档" to setOf(
            "Document", "Text", "Receipt", "Book", "Paper",
            "Handwriting", "Newspaper", "Magazine", "Poster"
        ),
        "建筑" to setOf(
            "Building", "Architecture", "Skyscraper", "House",
            "Tower", "Bridge", "Castle", "Church", "City", "Street"
        ),
        "交通工具" to setOf(
            "Car", "Vehicle", "Bicycle", "Motorcycle", "Train",
            "Airplane", "Boat", "Ship", "Bus", "Truck"
        ),
        "夜景" to setOf("Night", "Lighting", "Fireworks", "Stars")
    )

    private val LABEL_TO_CATEGORY: Map<String, String> = buildMap {
        for ((cat, labels) in SCENE_CATEGORIES) {
            for (label in labels) put(label, cat)
        }
    }

    /** Labels that describe people — scenes skip them (人物页 covers it). */
    private val EXCLUDED_LABELS = setOf(
        "Person", "Face", "Smile", "Human", "Man", "Woman", "Child",
        "People", "Selfie", "Portrait", "Fashion", "Clothing"
    )

    /** Chinese names for common unmapped labels (fallback scenes). */
    private val LABEL_ZH = mapOf(
        "Toy" to "玩具", "Game" to "游戏", "Music" to "音乐",
        "Art" to "艺术", "Sport" to "运动", "Ball" to "球类",
        "Computer" to "电脑", "Phone" to "手机", "Watch" to "手表",
        "Bag" to "包包", "Shoe" to "鞋子", "Glasses" to "眼镜",
        "Jewelry" to "首饰", "Furniture" to "家具", "Room" to "室内",
        "Kitchen" to "厨房", "Bathroom" to "浴室", "Bedroom" to "卧室"
    )
}

/**
 * Background precompute for 人物/地点/场景. Mirrors
 * [AnalysisWorker]'s device-proven patterns: expedited KEEP
 * enqueue, defer while subtitles generate or the SoC is at
 * CRITICAL thermal status, foreground service on the long
 * first pass so Samsung's freezer cannot stall it.
 */
class PeoplePlacesWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (isThermallyThrottled(context)) return Result.retry()
        val subtitleActive = runCatching {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWork(
                    com.cjy.gallery.subtitle.SubtitleGenQueue.WORK_NAME
                ).get().any {
                    it.state == androidx.work.WorkInfo.State.RUNNING ||
                        it.state == androidx.work.WorkInfo.State.ENQUEUED
                }
        }.getOrDefault(false)
        if (subtitleActive) return Result.retry()
        val firstPass = !File(context.filesDir, "people-places.json").exists()
        if (firstPass) runCatching { setForeground(foregroundInfo(context)) }
        return try {
            PeoplePlaces.runPass(context)
            // 自动添加相册：本轮有新命中的照片时发增量通知。
            runCatching { AutoAlbums.checkAndNotify(context) }
            setProgress(workDataOf(KEY_STAGE to "完成", KEY_FRACTION to 1f))
            Result.success()
        } catch (e: Exception) {
            if (isStopped) Result.failure() else Result.retry()
        }
    }

    private fun isThermallyThrottled(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val pm = context.getSystemService(android.os.PowerManager::class.java)
            ?: return false
        return runCatching {
            pm.currentThermalStatus >=
                android.os.PowerManager.THERMAL_STATUS_CRITICAL
        }.getOrDefault(false)
    }

    private fun foregroundInfo(context: Context): androidx.work.ForegroundInfo {
        val channelId = "people-places"
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        if (nm?.getNotificationChannel(channelId) == null) {
            nm?.createNotificationChannel(
                android.app.NotificationChannel(
                    channelId, "人物与地点",
                    android.app.NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notification = androidx.core.app.NotificationCompat.Builder(context, channelId)
            .setContentTitle("拉画相册正在整理")
            .setContentText("后台整理人物、地点与场景，完成后打开即看结果")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (android.os.Build.VERSION.SDK_INT >= 29) {
            androidx.work.ForegroundInfo(
                4712, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            androidx.work.ForegroundInfo(4712, notification)
        }
    }

    companion object {
        const val UNIQUE_NAME = "people-places"
        private const val PERIODIC_NAME = "people-places-periodic"
        const val KEY_STAGE = "stage"
        const val KEY_FRACTION = "fraction"

        fun enqueueIncremental(context: Context) {
            val request = OneTimeWorkRequestBuilder<PeoplePlacesWorker>()
                .setExpedited(
                    androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME, ExistingWorkPolicy.KEEP, request
            )
        }

        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<PeoplePlacesWorker>()
                .setExpedited(
                    androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
        }

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<PeoplePlacesWorker>(
                24, TimeUnit.HOURS
            )
                .setConstraints(
                    Constraints.Builder().setRequiresBatteryNotLow(true).build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
            )
        }
    }
}
