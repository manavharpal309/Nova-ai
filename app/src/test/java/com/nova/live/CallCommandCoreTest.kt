package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallCommandCoreTest {

    @Test
    fun answersOnVoiceCommands() {
        val commands = listOf(
            "pick up", "Nova pick up", "pick up the call", "answer", "answer call",
            "attend", "receive", "accept call", "uthao", "call uthao", "phone uthao",
            "utha lo", "answer karo", "pickup"
        )
        commands.forEach { text ->
            assertEquals(text, CallCommandCore.Action.ANSWER, CallCommandCore.match(text))
        }
    }

    @Test
    fun rejectsOnVoiceCommands() {
        val commands = listOf(
            "reject", "Nova reject", "reject call", "decline", "decline call",
            "cut the call", "end call", "kaat do", "call kaat do", "kato",
            "mat uthao", "nahi uthao", "uthana mat", "don't answer", "don't pick up"
        )
        commands.forEach { text ->
            assertEquals(text, CallCommandCore.Action.REJECT, CallCommandCore.match(text))
        }
    }

    @Test
    fun rejectWinsOverAnswerInNegatedPhrase() {
        assertEquals(CallCommandCore.Action.REJECT, CallCommandCore.match("Nova mat uthao"))
        assertEquals(CallCommandCore.Action.REJECT, CallCommandCore.match("don't pick up"))
    }

    @Test
    fun ignoresSmallTalkAndEmpty() {
        assertNull(CallCommandCore.match(""))
        assertNull(CallCommandCore.match("   "))
        assertNull(CallCommandCore.match("Nova kya haal hai"))
        assertNull(CallCommandCore.match("hello"))
        assertNull(CallCommandCore.match("play music"))
    }
}
