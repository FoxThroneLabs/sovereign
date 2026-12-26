package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QsCoreTest {
    @Test
    fun parsesTheSettingAndDropsDuplicatesAndBlanks() {
        assertEquals(listOf("wifi", "bt", "custom(a.b/a.b.C)"), QsCore.parse("wifi, bt,,wifi,custom(a.b/a.b.C)"))
        assertTrue(QsCore.parse("null").isEmpty())
    }

    @Test
    fun movesStayInsideTheList() {
        val l = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), QsCore.move(l, 1, -1))
        assertEquals(l, QsCore.move(l, 0, -1))
        assertEquals(l, QsCore.move(l, 2, 1))
    }

    @Test
    fun addableSkipsTilesInUse() {
        assertEquals(listOf("dark", "custom(x.y/x.y.T)"), QsCore.addable(listOf("wifi"), listOf("wifi", "dark"), listOf("custom(x.y/x.y.T)")))
    }

    @Test
    fun neverWritesAnEmptyPanelOrUnsafeText() {
        assertNull(QsCore.writeCommand(emptyList()))
        assertNull(QsCore.writeCommand(listOf("wifi'; reboot; '")))
        val cmd = QsCore.writeCommand(listOf("wifi", "custom(a.b/a.b.C\$D)"))!!
        assertTrue(cmd.contains("cmd statusbar set-tiles 'wifi,custom(a.b/a.b.C\$D)'"))
        assertTrue(cmd.contains("else settings put secure sysui_qs_tiles 'wifi,custom(a.b/a.b.C\$D)'"))
    }
}
