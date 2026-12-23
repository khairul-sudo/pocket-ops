package dev.pocketops.core.agent

import dev.pocketops.core.model.AuditEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class AuditLogRepository(
    private val maxEntries: Int = 200,
) {
    private val _entries = MutableStateFlow<List<AuditEntry>>(emptyList())
    val entries: StateFlow<List<AuditEntry>> = _entries.asStateFlow()

    fun record(entry: AuditEntry) {
        _entries.update { current -> (listOf(entry) + current).take(maxEntries) }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
