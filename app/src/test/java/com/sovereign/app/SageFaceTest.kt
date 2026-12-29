package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Sage's face follows what the user says to Sage. */
class SageFaceTest {
    private fun check(face: SageFace, vararg texts: String) = texts.forEach { assertEquals(it, face, sageFaceFor(it)) }

    @Test fun huntTalkIsSecretive() = check(SageFace.SECRETIVE, "Give me an egg hint", "any clue?", "Which DOOR is it?", "one more riddle")
    @Test fun dangerIsAWarning() = check(SageFace.WARNING, "is this a scam?", "can I delete this", "will it brick my phone", "found malware", "I bricked it", "is there malware in this backdoor")
    @Test fun thanksIsPleased() = check(SageFace.PLEASED, "thank you", "Awesome", "it worked!")
    @Test fun bedtimeIsSleepy() = check(SageFace.SLEEPY, "goodnight Sage", "I'm tired", "I\u2019m so tired", "going to bed")
    @Test fun questionsAreThinking() = check(SageFace.THINKING, "What is root?", "how do modules work")
    @Test fun anythingElseIsDefault() = check(SageFace.DEFAULT, "", "hello", "open the vault", "show me my modules", "somehow", "WhatsApp")

    /** He stays in his place: no pose is so far out that he would cover the buttons or the messages. */
    @Test fun movesStaySmall() {
        for (face in SageFace.entries) for (busy in listOf(true, false)) for (i in 0..6000) {
            val p = SageMoves.pose(face, i / 100f, busy)
            assertTrue("$face $i $p", p.scale in 0.95f..1.15f && abs(p.turn) <= 9f && abs(p.x) <= 0.06f && abs(p.y) <= 0.08f)
        }
    }

    @Test fun onePoseFlowsIntoTheNext() {
        val a = SagePose(1f, 0f, 0f, 0f); val b = SagePose(1.1f, 6f, 0.04f, -0.02f)
        assertEquals(a, a.toward(b, 0f)); assertEquals(3f, a.toward(b, 0.5f).turn, 0.001f)
    }
}
