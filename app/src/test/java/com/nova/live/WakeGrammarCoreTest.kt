package com.nova.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeGrammarCoreTest {

    @Test
    fun buildsDefaultGrammarWithWakePhrasesAndCommands() {
        val grammar = WakeGrammarCore.build("Nova")
        assertTrue(grammar.startsWith("["))
        assertTrue(grammar.endsWith("]"))
        assertTrue(grammar.contains("\"nova\""))
        assertTrue(grammar.contains("\"hey nova\""))
        assertTrue(grammar.contains("\"hey no va\""))
        assertTrue(grammar.contains("\"nowa\""))
        assertTrue(grammar.contains("\"ultra\""))
        assertTrue(grammar.contains("\"hey ultra\""))
        assertTrue(grammar.contains("\"ultron\""))
        assertTrue(grammar.contains("\"[unk]\""))
        assertTrue(grammar.contains("\"weather\""))
        assertTrue(grammar.contains("\"batao\""))
    }

    @Test
    fun customWakeWordReplacesNovaPhrases() {
        val grammar = WakeGrammarCore.build("Jarvis")
        assertTrue(grammar.contains("\"jarvis\""))
        assertTrue(grammar.contains("\"hey jarvis\""))
        assertFalse(grammar.contains("\"hey nova\""))
        assertFalse(grammar.contains("\"nova\""))
        assertTrue(grammar.contains("\"hey ultra\""))
    }

    @Test
    fun emptyWakeFallsBackToNova() {
        val grammar = WakeGrammarCore.build("   ")
        assertTrue(grammar.contains("\"hey nova\""))
    }

    @Test
    fun escapesQuotesAndBackslashes() {
        val grammar = WakeGrammarCore.build("hey \"nova\"")
        assertTrue(grammar.contains("hey \\\"nova\\\""))
    }
}
