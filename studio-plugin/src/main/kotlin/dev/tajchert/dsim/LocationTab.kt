package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.SegmentedButton
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.tajchert.dsim.location.Coords
import dev.tajchert.dsim.location.Geo
import dev.tajchert.dsim.location.LatLon
import dev.tajchert.dsim.location.MapPanel
import dev.tajchert.dsim.location.Place
import dev.tajchert.dsim.location.PlaceSearch
import dev.tajchert.dsim.location.RouteData
import dev.tajchert.dsim.location.Routes
import dev.tajchert.dsim.location.SearchResult
import java.awt.BorderLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Files
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent

/**
 * Location: a map (click to move the device, draw or import a route and play it), a lat/lon form, location
 * on/off, saved places and route speed. Everything runs `dsim location ...` through [DsimController.run].
 */
class LocationTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Location"
    override val icon = AllIcons.General.Locate

    private enum class Speed(val label: String, val kmh: Int?) {
        WALK("Walk", 5), BIKE("Bike", 18), CAR("Car", 50), CUSTOM("Custom", null)
    }

    private val settings = DsimSettings.getInstance().state
    private val map = MapPanel(this)

    private var device: DeviceState? = null
    private var lastPort: Int? = null
    private var pendingSince = 0L
    private var updating = false

    // Route being edited. routeFile != null: imported file not edited since (passed to dsim as a path).
    private var routeFile: String? = null
    private var routeHasTimes = false
    private val undo = ArrayDeque<List<LatLon>>()
    private var routeBefore: List<LatLon> = emptyList()

    // Form
    private val latField = JBTextField(10)
    private val lonField = JBTextField(10)
    private val statusLabel = JBLabel()
    private val savedLabel = hintLabel()
    private val locationOn = JCheckBox("Location services on")
    private val searchField = SearchTextField(false)
    private val searchResult = hintLabel()
    private var lastSearch: SearchResult? = null
    private lateinit var searchMoveRow: com.intellij.ui.dsl.builder.Row
    private val placesModel = DefaultListModel<Place>()
    private val placesList = JBList(placesModel)
    private val routeSummary = JBLabel()
    private val routeState = hintLabel()
    private val loopBox = JCheckBox("Loop")
    private val fileTiming = JCheckBox("Use file timing")
    private val customSpeed = JBTextField(4)
    private lateinit var speedButtons: SegmentedButton<Speed>
    private lateinit var customRow: com.intellij.ui.dsl.builder.Row
    private lateinit var fileTimingRow: com.intellij.ui.dsl.builder.Row
    private val playButton = JButton("Play route", AllIcons.Actions.Execute)
    private val stopButton = JButton("Stop", AllIcons.Actions.Suspend)
    private lateinit var form: DialogPanel

    override val component: JComponent = buildComponent()

    init {
        map.onSetLocation = { setLocation(it) }
        map.onRouteChanged = { routeEdited() }
        // Never let bad saved state break the tool window (tabs are built when it opens).
        runCatching {
            val saved = Routes.parseSaved(settings.lastRoute)
            if (saved.size >= 2) map.route += saved
        }
        runCatching {
            if (settings.places.isEmpty()) settings.places = Place.DEFAULTS.map { it.encode() }.toMutableList()
            reloadPlaces()
        }
        routeBefore = map.route.toList()
        refreshRouteSummary()
    }

    // ---- layout ----

    private fun buildComponent(): JComponent {
        val toolbarGroup = DefaultActionGroup(
            modeAction(MapPanel.Mode.SET, "Click to Move Device", "Click the map to move the device there", AllIcons.General.Locate),
            modeAction(MapPanel.Mode.ROUTE, "Draw Route", "Click the map to add route points; drag to move, right-click to remove", AllIcons.Actions.Edit),
        ).apply {
            addSeparator()
            add(object : ToggleAction("Follow Device", "Keep the device marker centered", AllIcons.General.AutoscrollToSource) {
                override fun isSelected(e: AnActionEvent) = map.follow
                override fun setSelected(e: AnActionEvent, state: Boolean) { map.follow = state }
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
            })
            add(simpleAction("Zoom In", "Zoom in (+)", AllIcons.General.ZoomIn) { map.zoomBy(1, null) })
            add(simpleAction("Zoom Out", "Zoom out (-)", AllIcons.General.ZoomOut) { map.zoomBy(-1, null) })
            add(simpleAction("Show Route", "Fit the route in view", AllIcons.General.FitContent) {
                map.fit(map.route.ifEmpty { map.activeRoute })
            })
        }
        val toolbar = ActionManager.getInstance().createActionToolbar("DsimLocationMap", toolbarGroup, true)
        toolbar.targetComponent = map

        searchField.textEditor.emptyText.text = "Search a place or paste lat, lon"
        searchField.textEditor.toolTipText = "Press Enter to search (OpenStreetMap Nominatim)"
        searchField.addKeyboardListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) { search(searchField.text); e.consume() }
            }
        })

        val top = panel {
            row { cell(searchField).align(AlignX.FILL).resizableColumn() }
            searchMoveRow = row {
                cell(searchResult).resizableColumn()
                link("Move here") { lastSearch?.let { setLocation(it.pos) } }
            }.visible(false)
            row { cell(toolbar.component) }
        }.apply { border = JBUI.Borders.empty(4, 8, 0, 8) }

        val mapPanel = JPanel(BorderLayout()).apply {
            add(top, BorderLayout.NORTH)
            add(map, BorderLayout.CENTER)
        }

        form = buildForm()
        wireRoute()
        val scroll = tabScrollPane(form)
        return OnePixelSplitter(true, "dsim.location.split", 0.55f).apply {
            firstComponent = mapPanel
            secondComponent = scroll
        }
    }

    private fun buildForm(): DialogPanel = panel {
        row { cell(statusLabel) }
        row { cell(savedLabel) }.topGap(com.intellij.ui.dsl.builder.TopGap.NONE)
        row {
            cell(locationOn).applyToComponent {
                toolTipText = "Turn the device's location provider on or off (dsim location on|off)"
                addActionListener {
                    if (!updating) controller.run("location", if (isSelected) "on" else "off")
                }
            }
        }
        group("Position") {
            row("Latitude:") {
                cell(latField).align(AlignX.FILL)
                    .validationOnInput { Coords.latError(it.text)?.let { msg -> error(msg) } }
            }
            row("Longitude:") {
                cell(lonField).align(AlignX.FILL)
                    .validationOnInput { Coords.lonError(it.text)?.let { msg -> error(msg) } }
            }
            row {
                button("Set") { applyFields() }.applyToComponent { toolTipText = "Move the device here (Enter)" }
                button("Reset") { controller.run("location", "reset"); map.pendingPin = null }
                    .applyToComponent { toolTipText = "Forget the saved location; the device goes back to the default (Googleplex)" }
            }
        }
        group("Saved Places") {
            row {
                cell(placesPanel()).align(AlignX.FILL)
            }
        }
        group("Route") { routeSection() }
    }.also { p ->
        p.registerValidators(this)
        p.border = JBUI.Borders.empty(4, 8, 8, 8)
        for (f in listOf(latField, lonField)) {
            f.addActionListener { applyFields() }
            f.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) {
                    val pair = Coords.parsePair(f.text) ?: return
                    // Pasted "lat, lon" into one field: split into both.
                    ApplicationManager.getApplication().invokeLater {
                        latField.text = LatLon.num(pair.lat)
                        lonField.text = LatLon.num(pair.lon)
                    }
                }
            })
        }
    }

    private fun Panel.routeSection() {
        row { cell(routeSummary) }
        row { cell(routeState) }.topGap(com.intellij.ui.dsl.builder.TopGap.NONE)
        row("Speed:") {
            speedButtons = segmentedButton(Speed.entries) {
                text = it.label
                toolTipText = it.kmh?.let { k -> "$k km/h" } ?: "Your own speed"
            }
        }
        customRow = row("km/h:") {
            cell(customSpeed).validationOnInput {
                val v = it.text.trim().toIntOrNull()
                if (v == null || v !in 1..2000) error("1 to 2000 km/h") else null
            }
        }
        row {
            cell(loopBox).applyToComponent { toolTipText = "Start over from the first point at the end" }
        }
        fileTimingRow = row {
            cell(fileTiming).applyToComponent { toolTipText = "Play at the speed recorded in the file's timestamps" }
        }
        row {
            cell(playButton).applyToComponent { toolTipText = "Play the route on the device" }
            cell(stopButton).applyToComponent { toolTipText = "Stop at the current position" }
        }
        row {
            button("Import GPX/CSV...") { importRoute() }.applyToComponent {
                icon = AllIcons.Actions.MenuOpen
                toolTipText = "Load a route from a .gpx or .csv file (lat,lon[,seconds] per line)"
            }
            val edit = DefaultActionGroup(
                simpleAction("Undo", "Undo the last route change", AllIcons.Actions.Undo) { undoRoute() },
                simpleAction("Reverse", "Reverse the route", AllIcons.Actions.SwapPanels) { editRoute { it.reverse() } },
                simpleAction("Clear Route", "Remove all route points", AllIcons.Actions.GC) { editRoute { it.clear() } },
            )
            val tb = ActionManager.getInstance().createActionToolbar("DsimLocationRoute", edit, true)
            tb.targetComponent = map
            cell(tb.component)
        }
    }

    private fun wireRoute() {
        val initial = Speed.entries.firstOrNull { it.kmh == settings.routeSpeedKmh } ?: Speed.CUSTOM
        speedButtons.selectedItem = initial
        customSpeed.text = settings.routeSpeedKmh.toString()
        customRow.visible(initial == Speed.CUSTOM)
        speedButtons.whenItemSelected(this) { s ->
            customRow.visible(s == Speed.CUSTOM)
            s.kmh?.let { settings.routeSpeedKmh = it; customSpeed.text = it.toString() }
            refreshRouteSummary()
        }
        customSpeed.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                customSpeed.text.trim().toIntOrNull()?.takeIf { it in 1..2000 }?.let {
                    if (speedButtons.selectedItem == Speed.CUSTOM) settings.routeSpeedKmh = it
                }
                refreshRouteSummary()
            }
        })
        loopBox.isSelected = settings.routeLoop
        loopBox.addActionListener { settings.routeLoop = loopBox.isSelected }
        fileTiming.addActionListener { refreshRouteSummary() }
        fileTimingRow.visible(false)
        playButton.addActionListener { playRoute() }
        stopButton.addActionListener { stopRoute() }
    }

    private fun placesPanel(): JComponent {
        placesList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        placesList.visibleRowCount = 5
        placesList.emptyText.text = "No saved places"
        placesList.cellRenderer = object : ColoredListCellRenderer<Place>() {
            override fun customizeCellRenderer(list: JList<out Place>, value: Place, index: Int, selected: Boolean, hasFocus: Boolean) {
                val here = device?.let { currentPosition(it) }?.let { Geo.distanceM(it, value.pos) < 30 } == true
                icon = if (here) AllIcons.Actions.Checked else AllIcons.Nodes.Bookmark
                append(value.name, if (here) SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES else SimpleTextAttributes.REGULAR_ATTRIBUTES)
                append("  " + value.pos.format(), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                toolTipText = "Click to move the device to ${value.name}"
            }
        }
        placesList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.button != MouseEvent.BUTTON1) return
                val i = placesList.locationToIndex(e.point)
                if (i >= 0 && placesList.getCellBounds(i, i)?.contains(e.point) == true) applyPlace(placesModel[i])
            }
        })
        placesList.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) placesList.selectedValue?.let { applyPlace(it); e.consume() }
            }
        })
        return ToolbarDecorator.createDecorator(placesList)
            .setAddAction { addPlace() }
            .setAddActionName("Save Current Position")
            .setRemoveAction { placesList.selectedIndex.takeIf { it >= 0 }?.let { placesModel.remove(it); savePlaces() } }
            .setEditAction { renamePlace() }
            .setEditActionName("Rename")
            .setMoveUpAction { movePlace(-1) }
            .setMoveDownAction { movePlace(1) }
            .setPreferredSize(java.awt.Dimension(JBUI.scale(200), JBUI.scale(130)))
            .createPanel()
    }

    // ---- actions ----

    private fun setLocation(p: LatLon) {
        map.pendingPin = p
        pendingSince = System.currentTimeMillis()
        setFields(p)
        controller.run("location", p.latArg(), p.lonArg(), onError = {
            map.pendingPin = null
            controller.notify("Could not set location: $it", com.intellij.notification.NotificationType.ERROR)
        })
    }

    private fun applyFields() {
        if (Coords.latError(latField.text) != null || Coords.lonError(lonField.text) != null) return
        val p = LatLon(latField.text.trim().toDouble(), lonField.text.trim().toDouble())
        map.show(p)
        setLocation(p)
    }

    private fun applyPlace(p: Place) {
        map.show(p.pos, 12)
        setLocation(p.pos)
    }

    private fun addPlace() {
        val pos = device?.let { currentPosition(it) } ?: map.center
        val name = Messages.showInputDialog(project, "Name:", "Save Place", null, "Place ${placesModel.size() + 1}", null)
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return
        placesModel.addElement(Place(name, pos))
        savePlaces()
    }

    private fun renamePlace() {
        val i = placesList.selectedIndex.takeIf { it >= 0 } ?: return
        val p = placesModel[i]
        val name = Messages.showInputDialog(project, "Name:", "Rename Place", null, p.name, null)
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return
        placesModel[i] = p.copy(name = name)
        savePlaces()
    }

    private fun movePlace(d: Int) {
        val i = placesList.selectedIndex
        val j = i + d
        if (i < 0 || j !in 0 until placesModel.size()) return
        val p = placesModel.remove(i)
        placesModel.add(j, p)
        placesList.selectedIndex = j
        savePlaces()
    }

    private fun savePlaces() {
        settings.places = (0 until placesModel.size()).map { placesModel[it].encode() }.toMutableList()
    }

    private fun reloadPlaces() {
        placesModel.clear()
        settings.places.mapNotNull { Place.decode(it) }.forEach { placesModel.addElement(it) }
    }

    private fun search(text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        Coords.parsePair(q)?.let { showSearch(SearchResult(it.format(), it)); return }
        searchResult.text = "Searching..."
        searchMoveRow.visible(true)
        ApplicationManager.getApplication().executeOnPooledThread {
            val r = runCatching { PlaceSearch.search(q) }
            ApplicationManager.getApplication().invokeLater {
                val res = r.getOrNull()
                when {
                    r.isFailure -> { lastSearch = null; searchResult.text = "Search failed: ${r.exceptionOrNull()?.message}" }
                    res == null -> { lastSearch = null; searchResult.text = "Nothing found" }
                    else -> showSearch(res)
                }
            }
        }
    }

    private fun showSearch(r: SearchResult) {
        lastSearch = r
        searchResult.text = r.name.let { if (it.length > 60) it.take(57) + "..." else it }
        searchResult.toolTipText = r.name
        searchMoveRow.visible(true)
        map.searchPin = r.pos
        map.show(r.pos, 13)
    }

    // ---- route ----

    private fun editRoute(change: (MutableList<LatLon>) -> Unit) {
        change(map.route)
        routeEdited()
        map.repaint()
    }

    /** Called after every change of map.route (map edits and buttons). */
    private fun routeEdited() {
        if (routeBefore != map.route) {
            undo.addLast(routeBefore)
            if (undo.size > 50) undo.removeFirst()
        }
        routeBefore = map.route.toList()
        routeFile = null
        routeHasTimes = false
        fileTimingRow.visible(false)
        map.routeEditable = Routes.isEditable(map.route.size)
        if (map.routeEditable) settings.lastRoute = Routes.encodeInline(map.route)
        refreshRouteSummary()
    }

    private fun undoRoute() {
        val prev = undo.removeLastOrNull() ?: return
        map.route.clear()
        map.route += prev
        routeBefore = prev
        routeFile = null
        routeHasTimes = false
        fileTimingRow.visible(false)
        map.routeEditable = Routes.isEditable(map.route.size)
        if (map.routeEditable) settings.lastRoute = Routes.encodeInline(map.route)
        map.repaint()
        refreshRouteSummary()
    }

    private fun importRoute() {
        val descriptor = FileChooserDescriptorFactory.singleFile()
            .withExtensionFilter("Route (GPX, CSV)", "gpx", "csv", "txt")
            .withTitle("Import Route")
        val file = FileChooser.chooseFile(descriptor, project, null) ?: return
        val path = file.toNioPath()
        // Read and parse off the EDT; apply on the EDT.
        ApplicationManager.getApplication().executeOnPooledThread {
            val r = runCatching { Routes.parseAny(Files.readAllBytes(path)) }
            ApplicationManager.getApplication().invokeLater({
                val data = r.getOrElse {
                    controller.notify("Could not read ${file.name}: ${it.message}", com.intellij.notification.NotificationType.ERROR)
                    return@invokeLater
                }
                if (data.points.size < 2) {
                    controller.notify("${file.name}: a route needs at least 2 points", com.intellij.notification.NotificationType.WARNING)
                    return@invokeLater
                }
                applyImported(data, path.toString())
            }, com.intellij.openapi.application.ModalityState.any())
        }
    }

    private fun applyImported(data: RouteData, path: String) {
        undo.addLast(map.route.toList())
        map.route.clear()
        map.route += data.points
        routeBefore = map.route.toList()
        routeFile = path
        routeHasTimes = data.hasTimes
        map.routeEditable = Routes.isEditable(data.points.size)
        fileTiming.isSelected = data.hasTimes
        fileTimingRow.visible(data.hasTimes)
        if (map.routeEditable) settings.lastRoute = Routes.encodeInline(map.route)
        map.fit(map.route)
        refreshRouteSummary()
    }

    private fun speedKmh(): Int? = when (val s = speedButtons.selectedItem) {
        null -> null
        Speed.CUSTOM -> customSpeed.text.trim().toIntOrNull()?.takeIf { it in 1..2000 }
        else -> s.kmh
    }

    private fun useFileTiming() = routeFile != null && routeHasTimes && fileTiming.isSelected

    private fun refreshRouteSummary() {
        val pts = map.route
        if (pts.size < 2) {
            routeSummary.text = if (pts.isEmpty()) "No route yet" else "1 point: add one more"
            routeSummary.toolTipText = "Draw a route on the map (pencil button) or import a GPX/CSV file"
        } else {
            val m = Geo.pathLengthM(pts)
            val kmh = speedKmh()
            val time = when {
                useFileTiming() -> "file timing"
                kmh != null -> "~" + Geo.formatDuration(Geo.durationS(m, kmh.toDouble()))
                else -> null
            }
            val src = routeFile?.let { " · " + java.io.File(it).name } ?: ""
            routeSummary.text = "${pts.size} points · ${Geo.formatDistance(m)}" + (time?.let { " · $it" } ?: "") + src
            routeSummary.toolTipText = null
        }
        updateButtons()
    }

    private fun playRoute() {
        if (map.route.size < 2) return
        val src = routeFile ?: Routes.encodeInline(map.route)
        val args = mutableListOf("route", src)
        if (!useFileTiming()) {
            val kmh = speedKmh() ?: return
            args += listOf("--speed", kmh.toString())
        }
        if (loopBox.isSelected) args += "--loop"
        map.follow = true
        map.pendingPin = null
        controller.run("location", *args.toTypedArray())
    }

    private fun stopRoute() {
        val d = device ?: return
        val p = d.live?.position?.let { LatLon(it.latitude, it.longitude) } ?: return
        controller.run("location", p.latArg(), p.lonArg())
    }

    // ---- state ----

    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {
        updating = true
        try {
            val switched = device?.port != lastPort
            this.device = device
            lastPort = device?.port
            if (switched) map.follow = true
            if (switched || device == null) map.pendingPin = null
            render(device)
        } finally {
            updating = false
        }
    }

    private fun currentPosition(d: DeviceState): LatLon? {
        d.live?.position?.let { return LatLon(it.latitude, it.longitude) }
        val a = d.settings.locationArgs
        if (d.settings.locationKind == "set" && a != null && a.size >= 2) return LatLon(a[0], a[1])
        return null
    }

    private fun render(d: DeviceState?) {
        if (d == null) {
            statusLabel.text = "No droidsim device"
            savedLabel.text = "Start one with dsim start, or from the toolbar"
            map.setDevice(null, false, null, null, 0)
            map.activeRoute = emptyList()
            locationOn.isEnabled = false
            updateButtons()
            return
        }
        val live = d.live?.position
        val s = d.settings
        val pos = currentPosition(d)
        val routing = live?.source == "route"
        map.setDevice(pos, live != null, live?.bearing?.takeIf { routing }, live?.accuracy,
            if (routing) DsimController.POLL_MS + 250 else 250)
        map.activeRoute = if (s.locationKind == "route") Routes.parseSaved(s.routePoints) else emptyList()

        // Pending click: done once the device reports it (or after a while).
        map.pendingPin?.let { pin ->
            val reached = pos != null && Geo.distanceM(pin, pos) < 50
            if (reached || System.currentTimeMillis() - pendingSince > 8_000) map.pendingPin = null
        }

        val enabled = d.live?.locationEnabled ?: (s.locationKind != "off")
        locationOn.isEnabled = true
        locationOn.isSelected = enabled
        statusLabel.icon = if (live != null) AllIcons.General.Locate else null
        statusLabel.text = when {
            live != null && !enabled -> "Location off"
            live != null -> live.let { "${LatLon(it.latitude, it.longitude).format()} · ${sourceText(it)}" }
            pos != null -> "Saved ${pos.format()}"
            else -> "Default location (Googleplex)"
        }
        savedLabel.text = when {
            live == null && s.locationKind == "route" -> "Route saved: plays when the app starts"
            live == null && s.locationKind != null -> "Saved: applied when the app starts"
            live == null -> "No app running"
            s.locationKind == "set" -> "Saved, re-applied on every app start"
            s.locationKind == "route" -> "Route saved" + if (s.routeLoop) ", loops" else ""
            s.locationKind == "off" -> "Saved: location off"
            else -> "Not saved: profile default"
        }
        routeState.text = when (live?.source) {
            "route" -> {
                val ar = map.activeRoute
                val speed = live.speed?.let { " · ${(it * 3.6).toInt()} km/h" } ?: ""
                if (ar.size >= 2) {
                    val total = Geo.pathLengthM(ar)
                    "Playing: ${Geo.formatDistance(Geo.alongM(ar, LatLon(live.latitude, live.longitude)))} of ${Geo.formatDistance(total)}$speed"
                } else "Playing$speed"
            }
            "route-end" -> "Route ended"
            else -> if (live == null && s.locationKind == "route") "Saved route plays when the app starts" else ""
        }
        if (!latField.hasFocus() && !lonField.hasFocus() && pos != null && !isEditingFields()) setFields(pos)
        placesList.repaint()
        updateButtons()
    }

    private var fieldsShown: LatLon? = null

    private fun setFields(p: LatLon) {
        fieldsShown = p
        latField.text = LatLon.num(p.lat)
        lonField.text = LatLon.num(p.lon)
    }

    /** True when the user typed something different from what we last showed. */
    private fun isEditingFields(): Boolean {
        val shown = fieldsShown ?: return false
        return latField.text != LatLon.num(shown.lat) || lonField.text != LatLon.num(shown.lon)
    }

    private fun sourceText(p: Position): String = when (p.source) {
        "route" -> "on route"
        "route-end" -> "route ended"
        "fixed" -> "fixed"
        null -> "live"
        else -> p.source
    }

    private fun updateButtons() {
        val d = device
        val playing = d?.live?.position?.source.let { it == "route" || it == "route-end" }
        playButton.isEnabled = d != null && map.route.size >= 2 && (useFileTiming() || speedKmh() != null)
        stopButton.isEnabled = d?.live?.position != null && playing
    }

    // ---- helpers ----

    private fun modeAction(mode: MapPanel.Mode, text: String, desc: String, icon: javax.swing.Icon) =
        object : ToggleAction(text, desc, icon) {
            override fun isSelected(e: AnActionEvent) = map.mode == mode
            override fun setSelected(e: AnActionEvent, state: Boolean) { if (state) map.mode = mode }
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
        }

    private fun simpleAction(text: String, desc: String, icon: javax.swing.Icon, run: () -> Unit): AnAction =
        object : DumbAwareAction(text, desc, icon) {
            override fun actionPerformed(e: AnActionEvent) = run()
        }

    private fun hintLabel() = JBLabel().apply {
        foreground = UIUtil.getContextHelpForeground()
        font = com.intellij.util.ui.JBFont.small()
    }

    companion object {
    }
}
