package com.nova.live

object WakeTrace {
    private val lock = Any()
    private val finals = ArrayDeque<String>()
    private val hits = ArrayDeque<String>()
    private val rejects = ArrayDeque<String>()

    @Volatile
    var grammarUsed: Boolean? = null

    @Volatile
    var wakeWordUsed: String = ""

    @Volatile
    var lastPartial: String = ""

    fun started(grammar: Boolean, wakeWord: String) {
        grammarUsed = grammar
        wakeWordUsed = wakeWord
    }

    fun partial(text: String) {
        if (text.isNotBlank()) lastPartial = text.take(160)
    }

    fun final(text: String) {
        if (text.isBlank()) return
        synchronized(lock) {
            finals.addLast(text.take(160))
            while (finals.size > 8) finals.removeFirst()
        }
    }

    fun hit(query: String, ultron: Boolean, heard: String) {
        synchronized(lock) {
            hits.addLast(
                (if (ultron) "ULTRA" else "NOVA") +
                    " q=\"" + query.take(80) + "\" h=\"" + heard.take(120) + "\""
            )
            while (hits.size > 4) hits.removeFirst()
        }
    }

    fun reject(reason: String, detail: String) {
        synchronized(lock) {
            rejects.addLast(reason.take(24) + " " + detail.take(120))
            while (rejects.size > 4) rejects.removeFirst()
        }
    }

    fun finalsSummary(): String = synchronized(lock) { finals.joinToString(" | ") }

    fun hitsSummary(): String = synchronized(lock) { hits.joinToString(" | ") }

    fun rejectsSummary(): String = synchronized(lock) { rejects.joinToString(" | ") }

    fun clear() {
        grammarUsed = null
        wakeWordUsed = ""
        lastPartial = ""
        synchronized(lock) {
            finals.clear()
            hits.clear()
            rejects.clear()
        }
    }
}
