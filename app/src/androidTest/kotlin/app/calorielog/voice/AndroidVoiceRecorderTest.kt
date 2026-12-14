package app.calorielog.voice

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Needs a phone or emulator: the real Android recorder is what is being tested. */
@RunWith(AndroidJUnit4::class)
class AndroidVoiceRecorderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val recorder = AndroidVoiceRecorder(context)

    @Before
    fun allowTheMicrophone() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
    }

    private fun leftovers() = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("voice-") }

    @Test
    fun aRecordingComesBackAsAacAndLeavesNoFile() {
        assertTrue(recorder.start {})
        Thread.sleep(2000)

        val audio = recorder.stop()

        assertNotNull(audio)
        // Every AAC frame in this format starts with twelve set bits.
        assertEquals(0xFF, audio!![0].toInt() and 0xFF)
        assertEquals(0xF0, audio[1].toInt() and 0xF0)
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun cancellingKeepsNothing() {
        assertTrue(recorder.start {})
        Thread.sleep(500)

        recorder.cancel()

        assertNull(recorder.stop())
        assertTrue(leftovers().isEmpty())
    }
}
