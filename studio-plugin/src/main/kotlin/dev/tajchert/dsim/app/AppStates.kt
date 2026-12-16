package dev.tajchert.dsim.app

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** One saved app-data snapshot, from `dsim snapshot list --json`. */
data class AppState(
    val name: String,
    val pkg: String,
    val created: Long,
    val versionName: String?,
    val size: Long,
)

object AppStates {
    /** Same rule as dsim's SNAP_NAME: starts with a letter or digit, then letters, digits, space and . , + ( ) ' - _ */
    private val NAME = Regex("^[\\p{L}\\p{N}][\\p{L}\\p{N}_ .,+()'-]{0,63}$")

    fun parse(json: String): List<AppState> =
        JsonParser.parseString(json).asJsonArray.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            AppState(
                name = o.get("name")?.asString ?: return@mapNotNull null,
                pkg = o.get("package")?.asString ?: return@mapNotNull null,
                created = o.get("created")?.takeIf { !it.isJsonNull }?.asLong ?: 0L,
                versionName = o.get("versionName")?.takeIf { !it.isJsonNull }?.asString,
                size = o.get("size")?.takeIf { !it.isJsonNull }?.asLong ?: 0L,
            )
        }

    /** Null when [name] is a valid snapshot name, else why not. */
    fun nameError(name: String, existing: Collection<String>): String? = when {
        name.isBlank() -> "Enter a name"
        name != name.trim() -> "No spaces at the start or end"
        !NAME.matches(name) -> "Letters, digits, spaces and . , + ( ) ' - _ only (max 64)"
        name in existing -> "A saved state with this name exists"
        else -> null
    }
}
