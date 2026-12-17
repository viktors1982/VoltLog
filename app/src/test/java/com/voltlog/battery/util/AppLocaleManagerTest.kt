package com.voltlog.battery.util

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLocaleManagerTest {

    @Test
    fun fromLanguageTag_resolvesEnglishLatvianAndSystemFallback() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTag(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTag(""))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTag("   "))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLanguageTag("en"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLanguageTag("en-US"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLanguageTag("EN_GB"))
        assertEquals(AppLanguage.LATVIAN, AppLanguage.fromLanguageTag("lv"))
        assertEquals(AppLanguage.LATVIAN, AppLanguage.fromLanguageTag("lv-LV"))
        assertEquals(AppLanguage.LATVIAN, AppLanguage.fromLanguageTag("LV_LV"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTag("de-DE"))
    }
}
