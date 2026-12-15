package org.leafoffice.feature.home

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingUriSafetyTest {
    private val pkg = "org.leafoffice.app"

    @Test fun acceptsOtherAppsContentUris() {
        assertTrue(isAcceptableIncoming("content://com.whatsapp.provider.media/item/1", pkg))
        assertTrue(isAcceptableIncoming("content://com.android.providers.downloads.documents/document/42", pkg))
    }

    @Test fun rejectsFileUris() {
        assertFalse(isAcceptableIncoming("file:///data/data/org.leafoffice.app/shared_prefs/leaf.xml", pkg))
        assertFalse(isAcceptableIncoming("FILE:///sdcard/Download/a.pdf", pkg))
    }

    @Test fun rejectsOurOwnProvider() {
        assertFalse(isAcceptableIncoming("content://org.leafoffice.app.files/incoming/1_a.pdf", pkg))
        assertFalse(isAcceptableIncoming("content://org.leafoffice.app/x", pkg))
    }

    @Test fun rejectsGarbage() {
        assertFalse(isAcceptableIncoming("not a uri", pkg))
        assertFalse(isAcceptableIncoming("content:///nohost", pkg))
        assertFalse(isAcceptableIncoming("http://example.com/a.pdf", pkg))
    }

    @Test fun extractionFiltersUnsafeEntries() {
        val out = extractIncomingUriStrings(
            Intent.ACTION_SEND_MULTIPLE, null, null,
            listOf("content://other/1", "file:///data/data/org.leafoffice.app/x", "content://org.leafoffice.app.files/y"),
            emptyList(),
            ownPackage = pkg,
        )
        assertEquals(listOf("content://other/1"), out)
    }
}
