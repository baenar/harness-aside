package com.github.baenar.harnessaside.ui

import com.github.baenar.harnessaside.claude.ClaudeHarness
import com.github.baenar.harnessaside.core.Harness
import com.github.baenar.harnessaside.core.HarnessAvailability
import com.github.baenar.harnessaside.core.HarnessRegistry
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.util.IconUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JPanel

/**
 * Empty-state panel: shown in the tool window when no harness session is active, and in a multi-session tab
 * until a harness is picked. Lists the harnesses from [HarnessRegistry] and hands the picked one to [onLaunch].
 * A harness whose CLI isn't installed is greyed out once [HarnessAvailability] says so; until then every card works.
 */
class HarnessLauncherPanel(
    private val project: Project,
    private val onLaunch: (Harness) -> Unit,
) : JBPanel<HarnessLauncherPanel>(BorderLayout()) {

    private var missing: Set<Harness> = emptySet()

    /** Greys out one card. */
    private val disablers = HashMap<Harness, () -> Unit>()

    init {
        border = JBUI.Borders.empty(16)
        background = UIUtil.getPanelBackground()

        val contentBox = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
        }

        // Header section
        val headerPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            alignmentX = LEFT_ALIGNMENT

            val titleLabel = JBLabel("Harness Aside").apply {
                font = JBFont.h3().asBold()
            }
            val subtitleLabel = JBLabel("Select an AI coding harness to launch in the side terminal:").apply {
                foreground = UIUtil.getContextHelpForeground()
                font = JBFont.regular()
            }

            add(titleLabel)
            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(subtitleLabel)
            add(Box.createVerticalStrut(JBUI.scale(16)))
        }
        contentBox.add(headerPanel)

        // List of supported harnesses
        val listPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            alignmentX = LEFT_ALIGNMENT
        }

        for (harness in HarnessRegistry.registered) {
            listPanel.add(createHarnessCard(harness))
            listPanel.add(Box.createVerticalStrut(JBUI.scale(8)))
        }

        contentBox.add(listPanel)
        contentBox.add(Box.createVerticalGlue())

        val scrollPane = JBScrollPane(contentBox).apply {
            border = BorderFactory.createEmptyBorder()
            isOpaque = false
            viewport.isOpaque = false
            horizontalScrollBarPolicy = JBScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        }

        add(scrollPane, BorderLayout.CENTER)

        val app = ApplicationManager.getApplication()
        app.executeOnPooledThread {
            val missing = HarnessAvailability.missing(project.basePath, HarnessRegistry.registered)
            app.invokeLater({ markMissing(missing) }, ModalityState.any(), project.disposed)
        }
    }

    private fun markMissing(harnesses: Set<Harness>) {
        missing = harnesses
        harnesses.forEach { disablers[it]?.invoke() }
    }

    private fun createHarnessCard(harness: Harness): JPanel {
        val defaultBorder = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(JBColor.border(), 1, true),
            JBUI.Borders.empty(12)
        )
        val hoverBorder = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(JBUI.CurrentTheme.Focus.focusColor(), 1, true),
            JBUI.Borders.empty(12)
        )

        val card = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
            border = defaultBorder
            background = UIUtil.getTextFieldBackground()
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(64))
            alignmentX = LEFT_ALIGNMENT
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }

        // Icon (sized consistently to match Claude's)
        val rawIcon = harness.icon
        val targetSize = ClaudeHarness.icon.iconWidth
        val icon = if (rawIcon.iconWidth > targetSize || rawIcon.iconHeight > targetSize) {
            IconUtil.resizeSquared(rawIcon, targetSize)
        } else {
            rawIcon
        }
        val iconLabel = JBLabel(icon)
        card.add(iconLabel, BorderLayout.WEST)

        // Details (Display Name & Executable)
        val nameLabel = JBLabel(harness.displayName).apply {
            font = JBFont.label().asBold()
        }
        val cmdLabel = JBLabel(harness.executable?.let { "Runs `$it`" } ?: "Plain shell").apply {
            foreground = UIUtil.getContextHelpForeground()
            font = JBFont.small()
        }
        val textPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false

            add(nameLabel)
            add(Box.createVerticalStrut(JBUI.scale(2)))
            add(cmdLabel)
        }
        card.add(textPanel, BorderLayout.CENTER)

        // Start Button
        val launchBtn = JButton("Start").apply {
            isFocusable = false
            font = JBFont.small().asBold()
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addActionListener {
                launchHarness(harness)
            }
        }
        card.add(launchBtn, BorderLayout.EAST)

        // Clicking anywhere on card launches harness
        card.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                launchHarness(harness)
            }

            override fun mouseEntered(e: MouseEvent) {
                if (harness !in missing) card.border = hoverBorder
            }

            override fun mouseExited(e: MouseEvent) {
                card.border = defaultBorder
            }
        })

        disablers[harness] = {
            val hint = "`${harness.executable}` isn't installed, or isn't on the terminal's PATH"
            for (part in listOf(iconLabel, nameLabel, cmdLabel, launchBtn)) {
                part.isEnabled = false
                part.toolTipText = hint
            }
            cmdLabel.text = "`${harness.executable}` not found"
            card.toolTipText = hint
            card.cursor = Cursor.getDefaultCursor()
            card.border = defaultBorder
        }

        return card
    }

    private fun launchHarness(harness: Harness) {
        if (harness !in missing) onLaunch(harness)
    }
}
