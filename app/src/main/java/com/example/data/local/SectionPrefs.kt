package com.example.data.local

import android.content.Context
import com.example.data.model.Sections
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which collapsible sections the user has opened or closed, kept between app launches. */
class SectionPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("aura_section_prefs", Context.MODE_PRIVATE)
    private val _collapsed = MutableStateFlow(load())
    /** Only sections the user has changed; see [isCollapsed] for the rest. */
    val collapsed: StateFlow<Map<String, Boolean>> = _collapsed.asStateFlow()

    private fun load(): Map<String, Boolean> =
        prefs.all.mapNotNull { (k, v) -> (v as? Boolean)?.let { k to it } }.toMap()

    fun isCollapsed(key: String): Boolean = _collapsed.value[key] ?: Sections.collapsedByDefault(key)

    fun set(key: String, collapsed: Boolean) {
        prefs.edit().putBoolean(key, collapsed).apply()
        _collapsed.value = _collapsed.value + (key to collapsed)
    }

    fun toggle(key: String) = set(key, !isCollapsed(key))

    /** Drops a section that no longer exists (a deleted folder or project). */
    fun forget(key: String) {
        prefs.edit().remove(key).apply()
        _collapsed.value = _collapsed.value - key
    }
}

/** Whether [key] is collapsed in a [SectionPrefs.collapsed] snapshot. */
fun Map<String, Boolean>.isCollapsed(key: String): Boolean = this[key] ?: Sections.collapsedByDefault(key)
