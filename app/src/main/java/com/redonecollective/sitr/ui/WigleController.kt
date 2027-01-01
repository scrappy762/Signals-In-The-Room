package com.redonecollective.sitr.ui

import com.redonecollective.sitr.data.WigleClient
import com.redonecollective.sitr.data.WigleKeyStore
import com.redonecollective.sitr.domain.net.Wigle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** WiGLE lookups and the operator's key for them. Nothing is sent until [look] or [test] is called. */
class WigleController(private val scope: CoroutineScope, filesDir: File) {
    sealed class Answer {
        data object Asking : Answer()
        data class Got(val found: Wigle.Found) : Answer()
        data class Failed(val why: String) : Answer()
    }

    data class Ui(
        val keySet: Boolean = false,
        val testing: Boolean = false,
        val note: String = "",
        val answers: Map<Wigle.Query, Answer> = emptyMap(),
    )

    private val keys = WigleKeyStore(File(filesDir, "wigle.json"))
    private val client = WigleClient(keys)
    private val _ui = MutableStateFlow(Ui(keySet = keys.read() != null))
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    fun saveKey(name: String, token: String): Boolean {
        val key = Wigle.key(name, token)
        if (key == null) {
            _ui.update { it.copy(note = "That does not look like a WiGLE key. Copy the API Name and API Token from your WiGLE account page.") }
            return false
        }
        val saved = runCatching { keys.save(key) }.isSuccess
        _ui.update {
            if (saved) it.copy(keySet = true, note = "Key saved on this phone.", answers = it.answers.filterValues { a -> a is Answer.Got })
            else it.copy(note = "The key could not be saved.")
        }
        return saved
    }

    fun removeKey() {
        keys.clear()
        _ui.update { it.copy(keySet = false, note = "Key removed.") }
    }

    fun test() {
        if (_ui.value.testing) return
        _ui.update { it.copy(testing = true, note = "Asking WiGLE\u2026") }
        scope.launch {
            val note = try {
                val who = withContext(Dispatchers.IO) { client.test() }
                if (who.isEmpty()) "The key works." else "The key works. Account: $who."
            } catch (e: Wigle.Problem) {
                e.message.orEmpty()
            }
            _ui.update { it.copy(testing = false, note = note) }
        }
    }

    fun look(query: Wigle.Query) {
        if (_ui.value.answers[query] is Answer.Asking) return
        _ui.update { it.copy(answers = it.answers + (query to Answer.Asking)) }
        scope.launch {
            val answer = try {
                Answer.Got(withContext(Dispatchers.IO) { client.look(query) })
            } catch (e: Wigle.Problem) {
                Answer.Failed(e.message.orEmpty())
            }
            _ui.update { it.copy(answers = it.answers + (query to answer)) }
        }
    }
}
