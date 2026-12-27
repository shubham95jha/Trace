package app.trace.android.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/** A speaker's name on the bare page can be read, whatever colours the wallpaper gives (decision 990). */
class SpeakerNameColourTest {
    private val bright = Color(0xFF7AE4FF)
    private val deep = Color(0xFF004F5C)
    private val darkPage = Color(0xFF000E15)
    private val lightPage = Color(0xFFF7FBFE)

    @Test
    fun onADarkPageTheBrightTone() {
        assertEquals(bright, readableOn(darkPage, ChipColours(container = bright, content = deep)))
        assertEquals(bright, readableOn(darkPage, ChipColours(container = deep, content = bright)))
    }

    @Test
    fun onALightPageTheDeepTone() {
        assertEquals(deep, readableOn(lightPage, ChipColours(container = bright, content = deep)))
        assertEquals(deep, readableOn(lightPage, ChipColours(container = deep, content = bright)))
    }
}
