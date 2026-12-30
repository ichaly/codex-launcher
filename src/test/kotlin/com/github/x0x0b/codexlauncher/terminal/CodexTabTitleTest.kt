package com.github.x0x0b.codexlauncher.terminal

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import javax.swing.JPanel

class CodexTabTitleTest : BasePlatformTestCase() {
    private fun tab(title: String): Content =
        ContentFactory.getInstance().createContent(JPanel(), title, false).also { content ->
            com.intellij.openapi.util.Disposer.register(testRootDisposable, content)
        }

    fun testCloseMiddleAndReuseFreeNumber() {
        val tabs = mutableListOf<Content>()
        for (title in listOf("Codex UI", "Codex UI (2)", "Codex UI (3)")) {
            assertEquals(title, nextCodexTabTitle(tabs))
            tabs.add(tab(title))
        }
        tabs.removeAt(1)
        assertEquals("Codex UI (2)", nextCodexTabTitle(tabs))
        assertEquals("Codex UI (3)", tabs.last().displayName)
    }

    fun testDuplicateAndSplitTabsDoNotConsumeAdditionalNumbers() {
        val first = tab("Codex UI")
        val tabs = listOf(first, first, tab("Codex UI (3)"), tab("Codex UI (3)"))
        assertEquals("Codex UI (2)", nextCodexTabTitle(tabs))
        assertEquals("Codex UI", nextCodexTabTitle(tabs.drop(2)))
    }

    fun testRestoredTabAndCustomTitlesAreReservedDuringCreation() {
        val creating = tab("Codex UI (2)")
        val custom = tab("Codex UI: docs")
        val tabs = listOf(tab("Codex UI"), custom, creating)
        assertEquals("Codex UI (2)", nextCodexTabTitle(tabs, creating))
        val restored = tab("Shell").apply { tabName = "Codex UI (2)" }
        assertEquals("Codex UI (3)", nextCodexTabTitle(tabs + restored, creating))
        assertEquals("Codex UI: docs", custom.displayName)
    }
}
