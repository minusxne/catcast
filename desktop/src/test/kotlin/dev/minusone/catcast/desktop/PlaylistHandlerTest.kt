package dev.minusone.catcast.desktop

import dev.minusone.catcast.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Flips the real default app for playlists and puts it back, so only with -Plive=true. */
class PlaylistHandlerTest {
    @Test fun `switches on and off again`() = runBlocking {
        assumeTrue(System.getProperty("live") == "true")
        assumeTrue(File(System.getProperty("user.home"), ".local/share/applications/catcast.desktop").exists())
        val settings = Settings(File.createTempFile("catcast", ".settings").apply { deleteOnExit() })
        val before = PlaylistHandler.isCatcast()
        PlaylistHandler.set(!before, settings)
        assertEquals(!before, PlaylistHandler.isCatcast())
        PlaylistHandler.set(before, settings)
        assertEquals(before, PlaylistHandler.isCatcast())
    }
}
