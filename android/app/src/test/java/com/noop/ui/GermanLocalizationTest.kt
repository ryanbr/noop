package com.noop.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import java.io.File

/**
 * Checks German navigation labels, blank values and the shared app name (#694).
 * Tools/i18n_audit.py checks for new missing translations across all shipped locales.
 */
class GermanLocalizationTest {

    private fun resFile(rel: String): File? {
        val userDir = File(System.getProperty("user.dir") ?: ".")
        // Gradle runs unit tests with the module dir (android/app) or the repo root as user.dir.
        return listOf(
            File(userDir, "src/main/res/$rel"),
            File(userDir, "android/app/src/main/res/$rel"),
            File(userDir, "app/src/main/res/$rel"),
        ).firstOrNull { it.exists() }
    }

    /** Parse a strings.xml into name -> value (translatable string elements only). */
    private fun parseStrings(file: File): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        // Construct kXML2's KXmlParser directly (the testImplementation dep). We avoid
        // XmlPullParserFactory.newInstance() because android.jar ships a *stub* factory whose
        // newInstance() throws "Stub!" on the JVM unit-test classpath (see AppleHealthImporterToleranceTest).
        val parser = Class.forName("org.kxml2.io.KXmlParser")
            .getDeclaredConstructor().newInstance() as XmlPullParser
        file.inputStream().use { input ->
            parser.setInput(input, "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "string") {
                    val name = parser.getAttributeValue(null, "name")
                    val value = parser.nextText()
                    if (name != null) out[name] = value
                }
                event = parser.next()
            }
        }
        return out
    }

    @Test
    fun germanResourcesContainNoBlankValuesOrBrandOverride() {
        val deFile = resFile("values-de/strings.xml")
        assumeTrue(
            "German strings.xml not found from user.dir=${System.getProperty("user.dir")}",
            deFile != null,
        )
        val de = parseStrings(deFile!!)

        // No German value may be blank (an empty <string> shows as nothing on screen).
        val blank = de.filterValues { it.isBlank() }.keys
        assertTrue("German has blank values for: $blank", blank.isEmpty())

        // app_name is NOT re-declared in German — it stays the one English brand value.
        assertFalse("app_name must not be redeclared in values-de", "app_name" in de)
    }

    @Test
    fun germanNavLabelsAreActuallyTranslated() {
        val enFile = resFile("values/strings.xml")
        val deFile = resFile("values-de/strings.xml")
        assumeTrue("strings.xml not found, skipping", enFile != null && deFile != null)
        val en = parseStrings(enFile!!)
        val de = parseStrings(deFile!!)

        // A spot-check on terms that MUST differ from English, so a stray English copy can't pass.
        val differs = mapOf(
            "nav_today" to "Heute",
            "nav_sleep" to "Schlaf",
            "nav_settings" to "Einstellungen",
            "nav_more" to "Mehr",
            "nav_health" to "Gesundheit",
        )
        for ((key, expected) in differs) {
            assertTrue("$key present in en", key in en)
            assertTrue(
                "$key should be German ($expected), was '${de[key]}'",
                de[key] == expected && de[key] != en[key],
            )
        }
    }
}
