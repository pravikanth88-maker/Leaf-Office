package org.leafoffice.feature.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

class WorkspaceViewModelTest {

    private fun doc(name: String) = DocumentRef("content://$name", name, FileKind.Pdf, "PDF")

    @Test
    fun openingTheSameFileTwiceReusesItsTab() {
        val vm = WorkspaceViewModel()
        vm.open(doc("a"))
        vm.open(doc("b"))
        vm.open(doc("a"))
        val s = vm.state.value
        assertEquals(2, s.windows.size)
        assertEquals("a", s.active?.doc?.name)
    }

    @Test
    fun closingActiveTabActivatesRightNeighbourThenLeft() {
        val vm = WorkspaceViewModel()
        listOf("a", "b", "c").forEach { vm.open(doc(it)) }
        val ids = vm.state.value.windows.map { it.id }

        vm.activate(ids[1])
        vm.close(ids[1])
        assertEquals(ids[2], vm.state.value.activeId)

        vm.close(ids[2])
        assertEquals(ids[0], vm.state.value.activeId)
    }

    @Test
    fun minimizeKeepsDocumentsAndRestoreBringsThemBack() {
        val vm = WorkspaceViewModel()
        vm.open(doc("a"))
        vm.toggleMaximize()
        vm.minimize()
        var s = vm.state.value
        assertFalse(s.visible)
        assertFalse(s.maximized)
        assertEquals(1, s.windows.size)

        vm.restore(s.windows.first().id)
        s = vm.state.value
        assertTrue(s.visible)
    }

    @Test
    fun closingLastTabHidesWorkspace() {
        val vm = WorkspaceViewModel()
        vm.open(doc("a"))
        vm.close(vm.state.value.activeId!!)
        val s = vm.state.value
        assertTrue(s.windows.isEmpty())
        assertNull(s.activeId)
        assertFalse(s.visible)
    }

    @Test
    fun splitScreenOpensAndClosesCleanly() {
        val vm = WorkspaceViewModel()
        vm.open(doc("a"))
        vm.open(doc("b"))
        val ids = vm.state.value.windows.map { it.id }

        vm.toggleSplit(ids[0])
        assertEquals(ids[1], vm.state.value.activeId)
        assertEquals(ids[0], vm.state.value.splitId)

        vm.closeSplit()
        assertNull(vm.state.value.splitId)

        vm.minimize()
        vm.restoreSplit(ids[0], ids[1])
        assertTrue(vm.state.value.visible)
        assertEquals(ids[0], vm.state.value.activeId)
        assertEquals(ids[1], vm.state.value.splitId)
    }
}
