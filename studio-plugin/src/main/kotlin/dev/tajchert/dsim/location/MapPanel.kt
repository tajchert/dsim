package dev.tajchert.dsim.location

import com.intellij.ide.BrowserUtil
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import javax.swing.JComponent
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * A native slippy map (no browser): OpenStreetMap tiles, recolored for dark IDE themes, the device marker (animated
 * between polls, with heading during routes), the device's active route, and an editable route.
 *
 * Mouse: drag = pan, wheel = zoom, click = [onSetLocation] (SET mode) or add a route point (ROUTE mode).
 * In ROUTE mode drag a point to move it, right-click it to remove it. Keyboard: +/- zoom, arrows pan.
 */
class MapPanel(parent: Disposable) : JComponent(), Disposable {
    enum class Mode { SET, ROUTE }

    var onSetLocation: (LatLon) -> Unit = {}
    var onRouteChanged: () -> Unit = {}
    var onFollowChanged: (Boolean) -> Unit = {}

    var mode = Mode.SET
        set(v) { field = v; updateCursor(null); repaint() }

    /** Keeps the device marker centered; turned off when the user pans. */
    var follow = true
        set(v) {
            if (field == v) return
            field = v
            if (v) shown?.let { center = it }
            onFollowChanged(v)
            repaint()
        }

    /** Editable route (ROUTE mode); call [onRouteChanged] semantics are on the caller after external edits. */
    val route = mutableListOf<LatLon>()
    /** Whether route points can be dragged/removed (off for big imported tracks). */
    var routeEditable = true
    /** The route the device has saved/plays now, drawn dashed under the editable one. */
    var activeRoute: List<LatLon> = emptyList()
        set(v) { if (field != v) { field = v; repaint() } }
    /** A clicked point waiting for the device to confirm it. */
    var pendingPin: LatLon? = null
        set(v) { field = v; repaint() }
    /** Last search result. */
    var searchPin: LatLon? = null
        set(v) { field = v; repaint() }

    var center = LatLon(37.422, -122.0841)
        set(v) { field = LatLon(v.lat.coerceIn(-Geo.MAX_LAT, Geo.MAX_LAT), Geo.wrapLon(v.lon)); repaint() }
    var zoom = 15
        private set

    // Device marker: [shown] is what we draw; it animates toward [target].
    private var shown: LatLon? = null
    private var target: LatLon? = null
    private var animFrom: LatLon? = null
    private var animStart = 0L
    private var animMs = 0L
    private var heading: Double? = null
    private var accuracyM: Double? = null
    /** Live = the app reports this position; else it is only what dsim saved. */
    private var markerLive = false
    private val animTimer = Timer(33) { stepAnimation() }

    private val tiles = TileCache(this) { repaint() }

    private var pressPoint: Point? = null
    private var pressCenter: Point2D.Double? = null
    private var dragging = false
    private var dragVertex = -1
    private var hoverVertex = -1
    private var wheelAcc = 0.0
    private var attributionRect: Rectangle? = null

    init {
        com.intellij.openapi.util.Disposer.register(parent, this)
        isFocusable = true
        isOpaque = true
        toolTipText = ""
        minimumSize = Dimension(JBUI.scale(200), JBUI.scale(160))
        preferredSize = Dimension(JBUI.scale(320), JBUI.scale(300))
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) = onPress(e)
            override fun mouseDragged(e: MouseEvent) = onDrag(e)
            override fun mouseReleased(e: MouseEvent) = onRelease(e)
            override fun mouseMoved(e: MouseEvent) = updateCursor(e.point)
            override fun mouseWheelMoved(e: MouseWheelEvent) = onWheel(e)
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
        addMouseWheelListener(mouse)
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val step = JBUI.scale(80).toDouble()
                when (e.keyCode) {
                    KeyEvent.VK_PLUS, KeyEvent.VK_EQUALS, KeyEvent.VK_ADD -> zoomBy(1, null)
                    KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT -> zoomBy(-1, null)
                    KeyEvent.VK_LEFT -> panBy(-step, 0.0)
                    KeyEvent.VK_RIGHT -> panBy(step, 0.0)
                    KeyEvent.VK_UP -> panBy(0.0, -step)
                    KeyEvent.VK_DOWN -> panBy(0.0, step)
                    else -> return
                }
                e.consume()
            }
        })
        ApplicationManager.getApplication().messageBus.connect(this)
            .subscribe(LafManagerListener.TOPIC, LafManagerListener { repaint() })
    }

    // ---- public API ----

    /**
     * Updates the device marker. [animateMs] > 0 moves it smoothly (route playback, ~ poll interval);
     * 0 snaps. Null [pos] hides it.
     */
    fun setDevice(pos: LatLon?, live: Boolean, bearing: Double?, accuracy: Double?, animateMs: Long) {
        markerLive = live
        heading = bearing
        accuracyM = accuracy
        if (pos == null) {
            shown = null; target = null; animTimer.stop(); repaint(); return
        }
        if (pos == target) { repaint(); return }
        val from = shown
        target = pos
        if (from == null || animateMs <= 0 || Geo.distanceM(from, pos) > 50_000) {
            shown = pos
            animTimer.stop()
            if (follow) center = pos
        } else {
            animFrom = from
            animStart = System.currentTimeMillis()
            animMs = animateMs
            animTimer.start()
        }
        repaint()
    }

    val devicePosition: LatLon? get() = target

    fun zoomBy(delta: Int, anchor: Point?) = setZoom(zoom + delta, anchor)

    fun setZoom(z: Int, anchor: Point? = null) {
        val nz = z.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (nz == zoom) return
        if (anchor != null && !follow) {
            // Keep the geo point under the cursor fixed.
            val geo = toGeo(anchor.x.toDouble(), anchor.y.toDouble())
            zoom = nz
            val p = toScreen(geo)
            panBy(p.x - anchor.x, p.y - anchor.y, keepFollow = true)
        } else {
            zoom = nz
        }
        repaint()
    }

    /** Centers on [p], zooming in to at least [minZoom]. */
    fun show(p: LatLon, minZoom: Int = 0) {
        follow = false
        if (zoom < minZoom) zoom = minZoom
        center = p
    }

    /** Fits the given points in view (route preview). */
    fun fit(pts: List<LatLon>) {
        if (pts.isEmpty()) return
        if (pts.size == 1) { show(pts[0], 14); return }
        follow = false
        val w = (width.takeIf { it > 0 } ?: preferredSize.width) - JBUI.scale(48)
        val h = (height.takeIf { it > 0 } ?: preferredSize.height) - JBUI.scale(48)
        var z = MAX_ZOOM
        while (z > MIN_ZOOM) {
            val xs = pts.map { Geo.lonToX(it.lon, z.toDouble()) }
            val ys = pts.map { Geo.latToY(it.lat, z.toDouble()) }
            if (xs.max() - xs.min() <= w && ys.max() - ys.min() <= h) break
            z--
        }
        zoom = z
        center = LatLon((pts.maxOf { it.lat } + pts.minOf { it.lat }) / 2, (pts.maxOf { it.lon } + pts.minOf { it.lon }) / 2)
    }

    // ---- geometry ----

    private fun centerWorld(): Point2D.Double =
        Point2D.Double(Geo.lonToX(center.lon, zoom.toDouble()), Geo.latToY(center.lat, zoom.toDouble()))

    private fun toScreen(p: LatLon): Point2D.Double {
        val c = centerWorld()
        return Point2D.Double(Geo.lonToX(p.lon, zoom.toDouble()) - c.x + width / 2.0,
            Geo.latToY(p.lat, zoom.toDouble()) - c.y + height / 2.0)
    }

    private fun toGeo(sx: Double, sy: Double): LatLon {
        val c = centerWorld()
        val z = zoom.toDouble()
        return LatLon(Geo.yToLat(c.y + sy - height / 2.0, z), Geo.wrapLon(Geo.xToLon(c.x + sx - width / 2.0, z)))
    }

    private fun panBy(dx: Double, dy: Double, keepFollow: Boolean = false) {
        if (!keepFollow) follow = false
        val c = centerWorld()
        val z = zoom.toDouble()
        center = LatLon(Geo.yToLat(c.y + dy, z), Geo.xToLon(c.x + dx, z))
    }

    private fun vertexAt(p: Point): Int {
        if (mode != Mode.ROUTE || !routeEditable) return -1
        val r = JBUI.scale(VERTEX_R + 3)
        for (i in route.indices.reversed()) {
            val s = toScreen(route[i])
            if (hypot(s.x - p.x, s.y - p.y) <= r) return i
        }
        return -1
    }

    // ---- input ----

    private fun onPress(e: MouseEvent) {
        requestFocusInWindow()
        pressPoint = e.point
        pressCenter = centerWorld()
        dragging = false
        dragVertex = if (SwingUtilities.isLeftMouseButton(e)) vertexAt(e.point) else -1
    }

    private fun onDrag(e: MouseEvent) {
        val p0 = pressPoint ?: return
        if (!dragging && hypot((e.x - p0.x).toDouble(), (e.y - p0.y).toDouble()) < JBUI.scale(4)) return
        dragging = true
        if (dragVertex >= 0) {
            route[dragVertex] = toGeo(e.x.toDouble(), e.y.toDouble())
            repaint()
            return
        }
        val c0 = pressCenter ?: return
        follow = false
        val z = zoom.toDouble()
        center = LatLon(Geo.yToLat(c0.y - (e.y - p0.y), z), Geo.xToLon(c0.x - (e.x - p0.x), z))
    }

    private fun onRelease(e: MouseEvent) {
        val wasDrag = dragging
        val v = dragVertex
        pressPoint = null
        dragging = false
        dragVertex = -1
        if (wasDrag) {
            if (v >= 0) onRouteChanged()
            return
        }
        attributionRect?.let { if (it.contains(e.point)) { BrowserUtil.browse("https://www.openstreetmap.org/copyright"); return } }
        val geo = toGeo(e.x.toDouble(), e.y.toDouble())
        when {
            SwingUtilities.isRightMouseButton(e) -> {
                val hit = vertexAt(e.point)
                if (hit >= 0) { route.removeAt(hit); onRouteChanged(); repaint() }
            }
            !SwingUtilities.isLeftMouseButton(e) -> {}
            mode == Mode.SET -> onSetLocation(geo)
            v < 0 && routeEditable -> { route += geo; onRouteChanged(); repaint() }
        }
    }

    private fun onWheel(e: MouseWheelEvent) {
        wheelAcc += e.preciseWheelRotation
        val steps = wheelAcc.toInt()
        if (steps != 0) {
            wheelAcc -= steps
            zoomBy(-steps.coerceIn(-1, 1), e.point)
        }
    }

    private fun updateCursor(p: Point?) {
        val over = p?.let { vertexAt(it) } ?: -1
        if (over != hoverVertex) { hoverVertex = over; repaint() }
        cursor = when {
            over >= 0 -> Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)
            p != null && attributionRect?.contains(p) == true -> Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            mode == Mode.ROUTE -> Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR)
            else -> Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
    }

    override fun getToolTipText(e: MouseEvent): String? {
        val i = vertexAt(e.point)
        return if (i >= 0) "Point ${i + 1}: drag to move, right-click to remove" else null
    }

    private fun stepAnimation() {
        val from = animFrom
        val to = target
        if (from == null || to == null) { animTimer.stop(); return }
        val t = ((System.currentTimeMillis() - animStart).toDouble() / animMs).coerceIn(0.0, 1.0)
        val p = LatLon(from.lat + (to.lat - from.lat) * t, from.lon + (to.lon - from.lon) * t)
        shown = p
        if (follow) center = p
        if (t >= 1.0) animTimer.stop()
        repaint()
    }

    // ---- painting ----

    override fun paintComponent(g0: Graphics) {
        val g = g0.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.color = BACKGROUND
            g.fillRect(0, 0, width, height)
            val missing = paintTiles(g)
            paintRoute(g, activeRoute, dashed = true)
            if (mode == Mode.ROUTE || route.isNotEmpty()) paintRoute(g, route, dashed = false)
            searchPin?.let { paintPin(g, it, SEARCH) }
            pendingPin?.let { paintPin(g, it, ACCENT) }
            paintMarker(g)
            paintScale(g)
            paintAttribution(g)
            when {
                missing > 0 && tiles.lastFailure > tiles.lastSuccess -> paintHint(g, "Map offline: controls still work")
                mode == Mode.ROUTE && route.isEmpty() -> paintHint(g, "Click the map to add route points")
            }
        } finally {
            g.dispose()
        }
    }

    /** Draws the visible tiles; returns how many are still missing. */
    private fun paintTiles(g: Graphics2D): Int {
        var missing = 0
        val style = if (JBColor.isBright()) TileStyle.LIGHT else TileStyle.DARK
        val c = centerWorld()
        val left = c.x - width / 2.0
        val top = c.y - height / 2.0
        val n = 1 shl zoom
        val tx0 = floor(left / Geo.TILE_SIZE).toInt()
        val ty0 = floor(top / Geo.TILE_SIZE).toInt()
        val tx1 = floor((left + width) / Geo.TILE_SIZE).toInt()
        val ty1 = floor((top + height) / Geo.TILE_SIZE).toInt()
        g.color = GRID
        for (ty in ty0..ty1) {
            if (ty < 0 || ty >= n) continue
            for (tx in tx0..tx1) {
                val sx = (tx * Geo.TILE_SIZE - left).roundToInt()
                val sy = (ty * Geo.TILE_SIZE - top).roundToInt()
                val key = TileKey(style, zoom, Math.floorMod(tx, n), ty)
                val img = tiles.get(key)
                if (img != null) {
                    g.drawImage(img, sx, sy, Geo.TILE_SIZE, Geo.TILE_SIZE, null)
                    continue
                }
                val fb = tiles.fallback(key)
                if (fb != null) {
                    val (parentImg, d) = fb
                    val part = parentImg.width shr d
                    val ox = (key.x and ((1 shl d) - 1)) * part
                    val oy = (key.y and ((1 shl d) - 1)) * part
                    g.drawImage(parentImg, sx, sy, sx + Geo.TILE_SIZE, sy + Geo.TILE_SIZE, ox, oy, ox + part, oy + part, null)
                } else {
                    g.drawRect(sx, sy, Geo.TILE_SIZE, Geo.TILE_SIZE)
                }
                missing++
            }
        }
        return missing
    }

    private fun paintRoute(g: Graphics2D, pts: List<LatLon>, dashed: Boolean) {
        if (pts.isEmpty()) return
        val screen = pts.map { toScreen(it) }
        if (screen.size >= 2) {
            val path = Path2D.Double()
            path.moveTo(screen[0].x, screen[0].y)
            for (p in screen.drop(1)) path.lineTo(p.x, p.y)
            val w = JBUI.scale(4).toFloat()
            if (dashed) {
                g.color = CASING
                g.stroke = BasicStroke(w + JBUI.scale(3), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(path)
                g.color = ROUTE_ACTIVE
                g.stroke = BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f,
                    floatArrayOf(JBUI.scale(1).toFloat(), JBUI.scale(8).toFloat()), 0f)
                g.draw(path)
            } else {
                g.color = CASING
                g.stroke = BasicStroke(w + JBUI.scale(3), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(path)
                g.color = ACCENT
                g.stroke = BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.draw(path)
            }
        }
        if (dashed || !routeEditable && pts.size > 2) {
            // Only start/end dots for the active or a large imported route.
            for ((i, p) in listOf(0, screen.lastIndex).distinct().map { it to screen[it] }) {
                paintDot(g, p, JBUI.scale(5).toDouble(), if (i == 0) START else END)
            }
            return
        }
        g.font = JBFont.small().asBold()
        val fm = g.fontMetrics
        val r = JBUI.scale(VERTEX_R).toDouble()
        for ((i, p) in screen.withIndex()) {
            val fill = when {
                i == 0 -> START
                i == screen.lastIndex && screen.size > 1 -> END
                else -> ACCENT
            }
            val rr = if (i == hoverVertex) r + JBUI.scale(2) else r
            paintDot(g, p, rr, fill)
            val label = "${i + 1}"
            g.color = java.awt.Color.WHITE
            g.drawString(label, (p.x - fm.stringWidth(label) / 2.0).toFloat(), (p.y + fm.ascent / 2.0 - 1).toFloat())
        }
    }

    private fun paintDot(g: Graphics2D, p: Point2D.Double, r: Double, fill: java.awt.Color) {
        val ring = JBUI.scale(2).toDouble()
        g.color = java.awt.Color.WHITE
        g.fill(Ellipse2D.Double(p.x - r - ring, p.y - r - ring, 2 * (r + ring), 2 * (r + ring)))
        g.color = fill
        g.fill(Ellipse2D.Double(p.x - r, p.y - r, 2 * r, 2 * r))
    }

    private fun paintPin(g: Graphics2D, geo: LatLon, color: java.awt.Color) {
        val p = toScreen(geo)
        val r = JBUI.scale(7).toDouble()
        g.stroke = BasicStroke(JBUI.scale(3).toFloat())
        g.color = CASING
        g.draw(Ellipse2D.Double(p.x - r, p.y - r, 2 * r, 2 * r))
        g.color = color
        g.stroke = BasicStroke(JBUI.scale(2).toFloat())
        g.draw(Ellipse2D.Double(p.x - r, p.y - r, 2 * r, 2 * r))
        g.fill(Ellipse2D.Double(p.x - 2, p.y - 2, 4.0, 4.0))
    }

    private fun paintMarker(g: Graphics2D) {
        val pos = shown ?: return
        val p = toScreen(pos)
        val color = if (markerLive) DEVICE else DEVICE_SAVED
        // Accuracy halo, in meters -> pixels.
        val mpp = metersPerPixel(pos.lat)
        val acc = accuracyM
        if (markerLive && acc != null && acc > 0) {
            val r = (acc / mpp).coerceAtMost(2000.0)
            if (r > JBUI.scale(10)) {
                g.color = JBColor(java.awt.Color(0x33, 0x7A, 0xFF, 40), java.awt.Color(0x55, 0x99, 0xFF, 50))
                g.fill(Ellipse2D.Double(p.x - r, p.y - r, 2 * r, 2 * r))
            }
        }
        heading?.let { h ->
            val len = JBUI.scale(30).toDouble()
            val a = Math.toRadians(h - 90)
            val spread = Math.toRadians(28.0)
            val cone = Path2D.Double()
            cone.moveTo(p.x, p.y)
            cone.lineTo(p.x + len * cos(a - spread), p.y + len * kotlin.math.sin(a - spread))
            cone.lineTo(p.x + len * cos(a + spread), p.y + len * kotlin.math.sin(a + spread))
            cone.closePath()
            val old = g.composite
            g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.6f)
            g.color = color
            g.fill(cone)
            g.composite = old
        }
        paintDot(g, p, JBUI.scale(7).toDouble(), color)
    }

    private fun metersPerPixel(lat: Double): Double =
        cos(Math.toRadians(lat)) * 2 * Math.PI * Geo.EARTH_RADIUS_M / Geo.worldSize(zoom.toDouble())

    private fun paintScale(g: Graphics2D) {
        val mpp = metersPerPixel(center.lat)
        val maxPx = JBUI.scale(90)
        val raw = mpp * maxPx
        val mag = 10.0.pow(floor(kotlin.math.log10(raw)))
        val nice = listOf(5.0, 2.0, 1.0).map { it * mag }.first { it <= raw }
        val px = (nice / mpp).roundToInt()
        val x = JBUI.scale(8)
        val y = height - JBUI.scale(8)
        val label = Geo.formatDistance(nice)
        g.font = JBFont.small()
        val fm = g.fontMetrics
        g.color = LABEL_BG
        g.fillRoundRect(x - JBUI.scale(4), y - fm.height - JBUI.scale(6), maxOf(px, fm.stringWidth(label)) + JBUI.scale(8),
            fm.height + JBUI.scale(10), JBUI.scale(6), JBUI.scale(6))
        g.color = UIUtil.getLabelForeground()
        g.stroke = BasicStroke(JBUI.scale(2).toFloat())
        g.drawLine(x, y - JBUI.scale(3), x, y)
        g.drawLine(x, y, x + px, y)
        g.drawLine(x + px, y - JBUI.scale(3), x + px, y)
        g.drawString(label, x, y - JBUI.scale(5))
    }

    private fun paintAttribution(g: Graphics2D) {
        val text = "© OpenStreetMap contributors"
        g.font = JBFont.small().deriveFont(JBFont.small().size2D - 1f)
        val fm = g.fontMetrics
        val pad = JBUI.scale(3)
        val w = fm.stringWidth(text) + 2 * pad
        val h = fm.height
        val r = Rectangle(width - w, height - h, w, h)
        attributionRect = r
        g.color = LABEL_BG
        g.fillRect(r.x, r.y, r.width, r.height)
        g.color = UIUtil.getContextHelpForeground()
        g.drawString(text, r.x + pad, r.y + fm.ascent)
    }

    private fun paintHint(g: Graphics2D, text: String) {
        g.font = JBFont.regular()
        val fm = g.fontMetrics
        val pad = JBUI.scale(6)
        val w = fm.stringWidth(text) + 2 * pad
        val x = (width - w) / 2
        val y = JBUI.scale(8)
        g.color = LABEL_BG
        g.fillRoundRect(x, y, w, fm.height + pad, JBUI.scale(8), JBUI.scale(8))
        g.color = UIUtil.getLabelForeground()
        g.drawString(text, x + pad, y + pad / 2 + fm.ascent)
    }

    override fun getAccessibleContext(): AccessibleContext {
        if (accessibleContext == null) {
            accessibleContext = object : AccessibleJComponent() {
                override fun getAccessibleRole() = AccessibleRole.PANEL
            }.also {
                it.accessibleName = "Map"
                it.accessibleDescription = "Click to move the device; drag to pan; plus and minus to zoom"
            }
        }
        return accessibleContext
    }

    override fun dispose() {
        animTimer.stop()
    }

    companion object {
        const val MIN_ZOOM = 2
        const val MAX_ZOOM = 19
        private const val VERTEX_R = 8

        private val BACKGROUND = JBColor(0xE8E8E3, 0x262626)
        private val GRID = JBColor(0xD6D6D0, 0x333333)
        private val LABEL_BG = JBColor(java.awt.Color(255, 255, 255, 200), java.awt.Color(30, 31, 34, 200))
        private val CASING = JBColor(java.awt.Color(255, 255, 255, 230), java.awt.Color(20, 20, 20, 200))
        private val ACCENT = JBColor(0x3574F0, 0x548AF7)
        private val START = JBColor(0x208A3C, 0x3D9A50)
        private val END = JBColor(0xDB3B4B, 0xE55765)
        private val SEARCH = JBColor(0xC27D04, 0xF2C55C)
        private val ROUTE_ACTIVE = JBColor(0x7A5CC2, 0xA88BEB)
        private val DEVICE = JBColor(0x1A73E8, 0x4C8DF6)
        private val DEVICE_SAVED = JBColor(0x8C8C8C, 0x8C8C8C)
    }
}
