package ru.seasonvar.tv.ui.catalog

import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import ru.seasonvar.tv.data.MarkupChangedException
import ru.seasonvar.tv.data.SiteHttpException

class LoadFailureTest {
    @Test fun knownFailuresOverrideTheScreenFallback() {
        for (fallback in listOf(LoadFailure.NETWORK, LoadFailure.MARKUP)) {
            assertEquals(LoadFailure.HTTP, LoadFailure.from(SiteHttpException(503), fallback))
            assertEquals(LoadFailure.NETWORK, LoadFailure.from(IOException(), fallback))
            assertEquals(LoadFailure.MARKUP, LoadFailure.from(MarkupChangedException(), fallback))
            assertEquals(fallback, LoadFailure.from(IllegalStateException(), fallback))
        }
    }

    @Test fun cancellationPropagates() {
        val cancelled = CancellationException()
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            LoadFailure.from(cancelled, LoadFailure.NETWORK)
        })
    }
}
