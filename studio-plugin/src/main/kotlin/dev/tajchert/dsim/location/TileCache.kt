package dev.tajchert.dsim.location

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.io.HttpRequests
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * Map look. Both use the OpenStreetMap standard tiles ("© OpenStreetMap contributors" attribution); DARK is the
 * same tile recolored (lightness inverted, hue kept) to sit well in dark IDE themes.
 * (CARTO basemaps now answer every keyless request with an "API key required" placeholder tile.)
 */
enum class TileStyle { LIGHT, DARK }

data class TileKey(val style: TileStyle, val z: Int, val x: Int, val y: Int)

/**
 * Fetches 256 px OpenStreetMap raster tiles off the EDT (one at a time per tile, at most 2 in parallel, with an
 * identifying User-Agent as the OSM tile policy asks), keeps a small LRU in memory and a 30-day disk cache under
 * the IDE system dir. [onLoaded] runs on the EDT when a requested tile arrives. Failed tiles are retried after a
 * minute, so the map works offline with whatever is cached.
 */
class TileCache(parent: Disposable, private val onLoaded: () -> Unit) : Disposable {
    private val memory = object : LinkedHashMap<TileKey, BufferedImage>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TileKey, BufferedImage>) = size > MEMORY_TILES
    }
    private val pending = ConcurrentHashMap.newKeySet<TileKey>()
    private val failedAt = ConcurrentHashMap<TileKey, Long>()
    private val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("Dsim Map Tiles", 2)
    @Volatile private var disposed = false
    private val dir: Path? = runCatching { PathManager.getSystemDir().resolve("dsim-tiles") }.getOrNull()

    /** Time of the last failed fetch / last successful load (EDT only); drives the "map offline" hint. */
    var lastFailure = 0L
        private set
    var lastSuccess = 0L
        private set

    init {
        com.intellij.openapi.util.Disposer.register(parent, this)
        executor.execute { runCatching { prune() } }
    }

    /** Keeps the disk cache under [DISK_CAP_BYTES] by deleting the oldest tiles. */
    private fun prune() {
        val root = dir ?: return
        if (!Files.isDirectory(root)) return
        val files = Files.walk(root).use { s ->
            s.filter { Files.isRegularFile(it) }.map { it to Files.getLastModifiedTime(it).toMillis() }.toList()
        }
        var total = files.sumOf { Files.size(it.first) }
        if (total <= DISK_CAP_BYTES) return
        for ((f, _) in files.sortedBy { it.second }) {
            if (total <= DISK_CAP_BYTES * 3 / 4) break
            total -= Files.size(f)
            Files.deleteIfExists(f)
        }
    }

    /** Cached tile or null (then a load starts). Call on the EDT. */
    fun get(key: TileKey): BufferedImage? {
        memory[key]?.let { return it }
        val failed = failedAt[key]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return null
        if (pending.add(key)) executor.execute { load(key) }
        return null
    }

    /** Best already-loaded lower-zoom tile covering [key] (to draw scaled while the real one loads). */
    fun fallback(key: TileKey): Pair<BufferedImage, Int>? {
        var k = key
        for (d in 1..4) {
            if (k.z == 0) return null
            k = TileKey(k.style, k.z - 1, k.x / 2, k.y / 2)
            memory[k]?.let { return it to d }
        }
        return null
    }

    private fun load(key: TileKey) {
        if (disposed) return
        val img = runCatching { (readDisk(key) ?: download(key))?.let { if (key.style == TileStyle.DARK) darken(it) else it } }
            .onFailure { thisLogger().debug("tile $key: ${it.message}") }
            .getOrNull()
        ApplicationManager.getApplication().invokeLater {
            pending.remove(key)
            if (disposed) return@invokeLater
            if (img != null) {
                memory[key] = img
                failedAt.remove(key)
                lastSuccess = System.currentTimeMillis()
                onLoaded()
            } else {
                failedAt[key] = System.currentTimeMillis()
                lastFailure = System.currentTimeMillis()
                onLoaded()
            }
        }
    }

    private fun file(key: TileKey): Path? = dir?.resolve("osm")?.resolve("${key.z}")?.resolve("${key.x}")?.resolve("${key.y}.png")

    private fun readDisk(key: TileKey): BufferedImage? {
        val f = file(key) ?: return null
        if (!Files.isRegularFile(f)) return null
        if (System.currentTimeMillis() - Files.getLastModifiedTime(f).toMillis() > TimeUnit.DAYS.toMillis(30)) return null
        return ImageIO.read(f.toFile())
    }

    private fun download(key: TileKey): BufferedImage? {
        val url = "https://tile.openstreetmap.org/${key.z}/${key.x}/${key.y}.png"
        val bytes = HttpRequests.request(url)
            .userAgent(USER_AGENT)
            .connectTimeout(10_000)
            .readTimeout(15_000)
            .readBytes(null)
        val img = ImageIO.read(ByteArrayInputStream(bytes)) ?: return null
        runCatching {
            val f = file(key) ?: return@runCatching
            Files.createDirectories(f.parent)
            Files.write(f, bytes)
        }
        return img
    }

    override fun dispose() {
        disposed = true
        memory.clear()
    }

    companion object {
        /** Dark variant: invert lightness (keep hue), compress into a dark range, mute saturation. */
        fun darken(src: BufferedImage): BufferedImage {
            val w = src.width
            val h = src.height
            val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val hsb = FloatArray(3)
            for (y in 0 until h) for (x in 0 until w) {
                val rgb = src.getRGB(x, y)
                java.awt.Color.RGBtoHSB((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, hsb)
                // Perceived lightness from the brightness/saturation pair, then inverted.
                val l = hsb[2] * (1 - hsb[1] / 2)
                val nl = 0.10f + 0.72f * (1 - l)
                out.setRGB(x, y, java.awt.Color.HSBtoRGB(hsb[0], hsb[1] * 0.55f, nl.coerceIn(0f, 1f)))
            }
            return out
        }

        const val USER_AGENT = "dsim-studio-plugin"
        private const val MEMORY_TILES = 300
        private const val RETRY_MS = 60_000L
        private const val DISK_CAP_BYTES = 200L * 1024 * 1024
    }
}
