package ar.edu.anden

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PanelState(
    val all: List<Robot> = emptyList(),
    val selected: String? = null,
    val lowOnly: Boolean = false,
    val checked: Set<String> = emptySet(),
    val busy: Boolean = false,
    val status: String = ""
) {
    val rows get() = if (lowOnly) all.filter { it.battery < 30 } else all
    val detail get() = all.find { it.id == selected }
}

class PanelModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val repo = FleetRepository(app)
    private val current = MutableStateFlow(PanelState(lowOnly = saved["lowOnly"] ?: false, selected = saved["selected"]))
    val state = current.asStateFlow()

    init { load(false) }

    fun inspect(robot: Robot) {
        saved["selected"] = robot.id
        current.update { it.copy(selected = robot.id) }
    }

    fun filter(on: Boolean) {
        saved["lowOnly"] = on
        current.update { it.copy(lowOnly = on) }
    }

    fun check() {
        val id = current.value.detail?.id ?: return
        viewModelScope.launch {
            val checked = withContext(Dispatchers.IO) {
                repo.check(id)
                repo.checked()
            }
            current.update { it.copy(checked = checked) }
        }
    }

    fun load(remote: Boolean) {
        if (current.value.busy) return
        current.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val rows = withContext(Dispatchers.IO) { if (remote) repo.refresh() else repo.local() }
                val checked = withContext(Dispatchers.IO) { repo.checked() }
                current.update { s ->
                    val selected = if (rows.any { it.id == s.selected }) s.selected else null
                    s.copy(all = rows, selected = selected, checked = checked,
                        status = if (remote) "Actualización recibida" else "Copia local")
                }
                saved["selected"] = current.value.selected
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: InvalidRound) {
                current.update { it.copy(status = "Ronda rechazada: ${error.message}. Se mantiene la copia anterior.") }
            } catch (error: Exception) {
                current.update { it.copy(status = "Lectura fallida. Podés reintentar.") }
            } finally {
                current.update { it.copy(busy = false) }
            }
        }
    }
    override fun onCleared() { repo.close() }
}
