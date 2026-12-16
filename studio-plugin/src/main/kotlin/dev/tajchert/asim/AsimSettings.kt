package dev.tajchert.asim

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel

/** Application-wide plugin settings (Settings > Tools > apksim). */
@Service(Service.Level.APP)
@State(name = "AsimSettings", storages = [Storage("asim.xml")])
class AsimSettings : PersistentStateComponent<AsimSettings.State> {
    class State {
        var asimPath: String = ""
        /** Saved places for the Location tab: "name|lat|lon" entries. */
        var places: MutableList<String> = mutableListOf()
        /** Last route the user played or drew, as asim inline points "lat,lon;lat,lon". */
        var lastRoute: String = ""
        var routeSpeedKmh: Int = 40
        var routeLoop: Boolean = false
    }

    private var state = State()
    override fun getState() = state
    override fun loadState(s: State) { state = s }

    var asimPath: String
        get() = state.asimPath
        set(v) { state.asimPath = v }

    companion object {
        fun getInstance(): AsimSettings = ApplicationManager.getApplication().getService(AsimSettings::class.java)
    }
}

class AsimConfigurable : BoundConfigurable("apksim") {
    override fun createPanel() = panel {
        val s = AsimSettings.getInstance()
        row("asim executable:") {
            textFieldWithBrowseButton(FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withTitle("asim executable"))
                .bindText({ s.asimPath }, { s.asimPath = it })
                .align(AlignX.FILL)
                .comment("Leave empty to use Homebrew's asim (${AsimCli.find()?.path ?: "not found"}).")
        }
    }
}
