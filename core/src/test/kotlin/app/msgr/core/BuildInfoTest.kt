package app.msgr.core

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BuildInfoTest {
    @Test
    fun `version is semver`() {
        assertTrue(Regex("""\d+\.\d+\.\d+""").matches(BuildInfo.VERSION), BuildInfo.VERSION)
    }
}
