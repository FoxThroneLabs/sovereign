package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Sage's face follows what the user says to Sage. */
class SageFaceTest {
    private fun check(face: SageFace, vararg texts: String) = texts.forEach { assertEquals(it, face, sageFaceFor(it)) }

    @Test fun huntTalkIsSecretive() = check(SageFace.SECRETIVE, "Give me an egg hint", "any clue?", "Which DOOR is it?", "one more riddle")
    @Test fun dangerIsAWarning() = check(SageFace.WARNING, "is this a scam?", "can I delete this", "will it brick my phone", "found malware", "I bricked it", "is there malware in this backdoor")
    @Test fun thanksIsPleased() = check(SageFace.PLEASED, "thank you", "Awesome", "it worked!")
    @Test fun bedtimeIsSleepy() = check(SageFace.SLEEPY, "goodnight Sage", "I'm tired", "I\u2019m so tired", "going to bed")
    @Test fun questionsAreThinking() = check(SageFace.THINKING, "What is root?", "how do modules work")
    @Test fun anythingElseIsDefault() = check(SageFace.DEFAULT, "", "hello", "open the vault", "show me my modules", "somehow", "WhatsApp")
}
