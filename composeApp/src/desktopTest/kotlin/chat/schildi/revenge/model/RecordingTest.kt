package chat.schildi.revenge.model

import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.*
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class RecordingTest {
    @Test fun mapping() {
        val source = MediaSource("mxc://example.org/media")
        val voice = VoiceMessageType("voice", null, null, source, null, null)
        assertTrue(voice.mediaShape().transcribable)
        assertTrue(voice.isForwardable())
        assertEquals(MediaShape(MediaMode.PREREC), AudioMessageType("audio", null, null, source, null).mediaShape())
        assertEquals(MediaShape(MediaMode.PREREC, MediaMode.PREREC),
            VideoMessageType("video", null, null, source, null).mediaShape())
        assertEquals(MediaShape(), ImageMessageType("image", null, null, source, null).mediaShape())
        assertFalse(MediaShape(MediaMode.STREAM).inlineAudio)
        assertTrue(MediaShape(MediaMode.STREAM).transcribable)
        assertTrue(MediaShape(MediaMode.PREREC, MediaMode.PREREC).transcribable)
        assertFalse(MediaShape().transcribable)
    }

    @Test fun history() {
        val dir = createTempDirectory().toFile()
        try {
            val file = dir.resolve("state")
            val history = Listening(file, 2)
            history.save()
            history["a/1"] = Progress(50, 100)
            assertFalse(history["a/1"].heard)
            history["b/1"] = Progress(10, 100, true)
            history["a/1"] = Progress(100, 100, true, true)
            history["a/2"] = Progress(20, 100, true)
            history.speed = 1.5f
            history.save()
            val restored = Listening(file, 2)
            assertTrue(restored["a/1"].finished)
            assertEquals(20L, restored["a/2"].position)
            assertFalse(restored["b/1"].heard)
            assertEquals(1.5f, restored.speed)
            restored.retain(listOf("b"))
            assertEquals(Progress(), restored["a/1"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun malformedHistoryDoesNotHideLaterEntries() {
        val dir = createTempDirectory().toFile()
        try {
            val file = dir.resolve("state")
            file.writeText("0=bad\n1=x,2,true,false,a/1\n2=10,20,true,false,a/2\n")
            val restored = Listening(file)
            assertEquals(1f, restored.speed)
            assertEquals(Progress(10, 20, true), restored["a/2"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun speedAndQueue() {
        assertEquals(listOf(1.5f, 2f, 1f), listOf(1f, 1.5f, 2f).map(::nextSpeed))
        assertEquals("b", listOf("a", "b", "c").nextUnheard { it == "a" })
        assertNull(listOf("a").nextUnheard { true })
    }
}
