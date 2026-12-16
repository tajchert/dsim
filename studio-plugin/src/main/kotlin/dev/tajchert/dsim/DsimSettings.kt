package dev.tajchert.dsim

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

/** Application-wide plugin settings (Settings > Tools > droidsim). */
@Service(Service.Level.APP)
@State(name = "DsimSettings", storages = [Storage("dsim.xml")])
class DsimSettings : PersistentStateComponent<DsimSettings.State> {
    class State {
        var dsimPath: String = ""
        /** Saved places for the Location tab: "name|lat|lon" entries. */
        var places: MutableList<String> = mutableListOf()
        /** Last route the user played or drew, as dsim inline points "lat,lon;lat,lon". */
        var lastRoute: String = ""
        var routeSpeedKmh: Int = 40
        var routeLoop: Boolean = false
    }

    private var state = State()
    override fun getState() = state
    override fun loadState(s: State) { state = s }

    var dsimPath: String
        get() = state.dsimPath
        set(v) { state.dsimPath = v }

    companion object {
        fun getInstance(): DsimSettings = ApplicationManager.getApplication().getService(DsimSettings::class.java)
    }
}

class DsimConfigurable : BoundConfigurable("droidsim") {
    override fun createPanel() = panel {
        val s = DsimSettings.getInstance()
        row("dsim executable:") {
            textFieldWithBrowseButton(FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withTitle("dsim executable"))
                .bindText({ s.dsimPath }, { s.dsimPath = it })
                .align(AlignX.FILL)
                .comment("Leave empty to use Homebrew's dsim (${DsimCli.find()?.path ?: "not found"}).")
        }
    }
}
