package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.ui.screens.settings.utmTagged
import org.junit.Assert.assertEquals
import org.junit.Test

class UtmTest {
    @Test fun addsQueryWhenNone() {
        assertEquals(
            "https://liliumapps.com?utm_source=tesselpass_android&utm_campaign=settings_website",
            utmTagged("https://liliumapps.com", "settings_website"),
        )
    }

    @Test fun appendsToExistingQuery() {
        assertEquals(
            "market://dev?id=1&utm_source=tesselpass_android&utm_campaign=settings_more_apps",
            utmTagged("market://dev?id=1", "settings_more_apps"),
        )
    }

    @Test fun keepsFragmentLast() {
        assertEquals(
            "https://liliumapps.com/a?b=c&utm_source=tesselpass_android&utm_campaign=x#top",
            utmTagged("https://liliumapps.com/a?b=c#top", "x"),
        )
    }
}
