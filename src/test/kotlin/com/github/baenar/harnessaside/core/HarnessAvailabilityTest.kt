package com.github.baenar.harnessaside.core

import org.junit.Assert.assertEquals
import org.junit.Test
import javax.swing.Icon

/** The PATH lookup for a project outside WSL. The WSL one needs a distro, which CI runners don't have. */
class HarnessAvailabilityTest {

    private fun harness(executable: String?) = object : Harness {
        override val id = executable ?: "shell"
        override val displayName = id
        override val executable = executable
        override val icon: Icon get() = error("unused")
    }

    @Test
    fun `a CLI on the PATH is installed, an unknown one isn't, and a plain shell always is`() {
        val git = harness("git")
        val unknown = harness("mokk-surely-not-installed")
        val shell = harness(null)

        assertEquals(setOf(unknown), HarnessAvailability.missing("/some/project", listOf(git, unknown, shell)))
    }
}
