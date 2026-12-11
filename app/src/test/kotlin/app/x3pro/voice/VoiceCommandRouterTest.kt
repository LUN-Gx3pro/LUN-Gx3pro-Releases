package app.x3pro.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandRouterTest {

    @Test fun settingsIsNotMistakenForReadings() {
        assertEquals(VoiceIntent.SETTINGS, VoiceCommandRouter.match("افتح الإعدادات"))
        assertEquals(VoiceIntent.SETTINGS, VoiceCommandRouter.match("اعدادات"))
        assertEquals(VoiceIntent.READINGS, VoiceCommandRouter.match("عداد السرعة"))
    }

    @Test fun spellingVariantsMatch() {
        assertEquals(VoiceIntent.MAPS, VoiceCommandRouter.match("افتح الخريطة"))
        assertEquals(VoiceIntent.MAPS, VoiceCommandRouter.match("افتح الخريطه"))
        assertEquals(VoiceIntent.QURAN, VoiceCommandRouter.match("شغّل القرآن الكريم"))
        assertEquals(VoiceIntent.QURAN, VoiceCommandRouter.match("شغل القران"))
        assertEquals(VoiceIntent.PRAYER, VoiceCommandRouter.match("مواقيت الصلاة"))
        assertEquals(VoiceIntent.READINGS, VoiceCommandRouter.match("قرائات السيارة"))
        assertEquals(VoiceIntent.READINGS, VoiceCommandRouter.match("قراءات السيارة"))
        assertEquals(VoiceIntent.HOME, VoiceCommandRouter.match("الرئيسية"))
    }

    @Test fun localActions() {
        assertEquals(VoiceIntent.VOLUME_UP, VoiceCommandRouter.match("ارفع الصوت"))
        assertEquals(VoiceIntent.VOLUME_DOWN, VoiceCommandRouter.match("اخفض الصوت"))
        assertEquals(VoiceIntent.TIME, VoiceCommandRouter.match("كم الساعة؟"))
    }

    @Test fun freeQuestionsAreNotCommands() {
        assertNull(VoiceCommandRouter.match("ما هي عاصمة فرنسا"))
        assertNull(VoiceCommandRouter.match("ما أفضل وقت لتغيير الزيت"))
        assertNull(VoiceCommandRouter.match(""))
    }

    @Test fun wakeWordKeepsOriginalSpellingOfRemainder() {
        assertEquals("افتح الخرائط", VoiceCommandRouter.extractWake("مرحبا جيلي افتح الخرائط"))
        assertEquals("ما هي عاصمة الجزائر؟", VoiceCommandRouter.extractWake("يا جيلي ما هي عاصمة الجزائر؟"))
        assertEquals("", VoiceCommandRouter.extractWake("مرحبا جيلي"))
        assertNull(VoiceCommandRouter.extractWake("افتح الراديو"))
        assertTrue(VoiceCommandRouter.isWakeOnly("هلا جيلي"))
        assertFalse(VoiceCommandRouter.isWakeOnly("هلا جيلي افتح الراديو"))
    }
}

class VoiceCommandRouterV160Test {

    @Test fun newLocalAnswers() {
        assertEquals(VoiceIntent.CAR_STATUS, VoiceCommandRouter.match("حالة السيارة"))
        assertEquals(VoiceIntent.ENGINE_TEMP, VoiceCommandRouter.match("كم حرارة المحرك"))
        assertEquals(VoiceIntent.BATTERY_VOLTAGE, VoiceCommandRouter.match("جهد البطارية"))
        assertEquals(VoiceIntent.PRAYER_NEXT, VoiceCommandRouter.match("متى الصلاة"))
        assertEquals(VoiceIntent.PRAYER_NEXT, VoiceCommandRouter.match("متى الأذان؟"))
        assertEquals(VoiceIntent.WEATHER_NOW, VoiceCommandRouter.match("كيف الطقس"))
    }

    @Test fun specificBeatsOpenScreen() {
        assertEquals(VoiceIntent.PRAYER, VoiceCommandRouter.match("افتح الصلاة"))
        assertEquals(VoiceIntent.QURAN, VoiceCommandRouter.match("شغل القرآن"))
        assertEquals(VoiceIntent.QURAN_STOP, VoiceCommandRouter.match("أوقف القرآن"))
        assertEquals(VoiceIntent.QURAN_STOP, VoiceCommandRouter.match("أوقف التلاوة"))
        assertEquals(VoiceIntent.QURAN_NEXT, VoiceCommandRouter.match("السورة التالية"))
    }

    @Test fun navigation() {
        assertEquals(VoiceIntent.NAVIGATE, VoiceCommandRouter.match("خذني إلى المطار"))
        assertEquals(NavRequest(NavKind.DESTINATION, "المطار"), VoiceCommandRouter.navRequest("خذني إلى المطار"))
        assertEquals(NavRequest(NavKind.NEAREST, "محطة وقود"), VoiceCommandRouter.navRequest("أقرب محطة وقود"))
        assertEquals(NavRequest(NavKind.NEAREST, "صيدلية"), VoiceCommandRouter.navRequest("ابحث عن أقرب صيدلية؟"))
        assertEquals(VoiceIntent.NAVIGATE, VoiceCommandRouter.match("أقرب مسجد"))
        // plain "open maps" still opens maps
        assertEquals(VoiceIntent.MAPS, VoiceCommandRouter.match("افتح الخرائط"))
        assertNull(VoiceCommandRouter.navRequest("افتح الخرائط"))
        // a sentence that only CONTAINS the word is a question for the assistant, not navigation
        assertNull(VoiceCommandRouter.navRequest("ما هو أقرب كوكب إلى الأرض وما سبب ذلك بالتفصيل الممل"))
        assertNull(VoiceCommandRouter.navRequest("هل أقرب"))
        // "اقربها" must not trigger "اقرب" (word boundary)
        assertNull(VoiceCommandRouter.navRequest("اقربها لي"))
    }

    @Test fun wakeThenNavigate() {
        val rest = VoiceCommandRouter.extractWake("مرحبا جيلي خذني إلى البيت")
        assertEquals("خذني إلى البيت", rest)
        assertEquals(NavRequest(NavKind.DESTINATION, "البيت"), VoiceCommandRouter.navRequest(rest!!))
    }
}

class VoiceNavigationTest {
    @Test fun destinationUrl() {
        val u = VoiceNavigation.mapsUrl(NavRequest(NavKind.DESTINATION, "مطار الجزائر"))
        assertTrue(u.startsWith("https://www.google.com/maps/dir/?api=1&destination="))
        assertTrue(u.contains("travelmode=driving"))
        assertFalse(u.contains(" "))
    }

    @Test fun nearestUrl() {
        val u = VoiceNavigation.mapsUrl(NavRequest(NavKind.NEAREST, "gas station"))
        assertEquals("https://www.google.com/maps/search/?api=1&query=gas+station", u)
    }

    @Test fun steeringKeys() {
        assertTrue(SteeringKeys.isVoiceKey(231))
        assertTrue(SteeringKeys.isVoiceKey(219))
        assertTrue(SteeringKeys.isVoiceKey(84))
        assertTrue(SteeringKeys.isVoiceKey(79))
        assertFalse(SteeringKeys.isVoiceKey(1042))   // car HOME key must keep going home
        assertFalse(SteeringKeys.isVoiceKey(1044))   // car BACK key
    }
}

class VoiceCommandRouterCloseTest {

    @Test fun closeRadioAndQuran() {
        assertEquals(VoiceIntent.CLOSE_RADIO, VoiceCommandRouter.match("أغلق الراديو"))
        assertEquals(VoiceIntent.CLOSE_RADIO, VoiceCommandRouter.match("اقفل الإذاعة"))
        assertEquals(VoiceIntent.CLOSE_RADIO, VoiceCommandRouter.match("أوقف الراديو"))
        assertEquals(VoiceIntent.CLOSE_QURAN, VoiceCommandRouter.match("أغلق القرآن"))
        assertEquals(VoiceIntent.CLOSE_QURAN, VoiceCommandRouter.match("اغلق القران الكريم"))
    }

    @Test fun closeAndroidAutoAndYoutube() {
        assertEquals(VoiceIntent.CLOSE_ANDROID_AUTO, VoiceCommandRouter.match("أغلق أندرويد أوتو"))
        assertEquals(VoiceIntent.CLOSE_ANDROID_AUTO, VoiceCommandRouter.match("اغلق اندرويد"))
        assertEquals(VoiceIntent.CLOSE_YOUTUBE, VoiceCommandRouter.match("أغلق يوتيوب"))
        assertEquals(VoiceIntent.CLOSE_YOUTUBE, VoiceCommandRouter.match("سكر اليوتيوب"))
    }

    @Test fun genericCloseGoesHome() {
        assertEquals(VoiceIntent.CLOSE_SCREEN, VoiceCommandRouter.match("أغلق"))
        assertEquals(VoiceIntent.CLOSE_SCREEN, VoiceCommandRouter.match("أغلق هذه الشاشة"))
        assertEquals(VoiceIntent.CLOSE_SCREEN, VoiceCommandRouter.match("أغلق الخرائط"))
    }

    @Test fun stopQuranStaysThePauseCommandAndOpenStaysOpen() {
        assertEquals(VoiceIntent.QURAN_STOP, VoiceCommandRouter.match("أوقف القرآن"))
        assertEquals(VoiceIntent.RADIO, VoiceCommandRouter.match("افتح الراديو"))
        assertEquals(VoiceIntent.QURAN, VoiceCommandRouter.match("شغل القرآن"))
        assertEquals(VoiceIntent.ANDROID_AUTO, VoiceCommandRouter.match("افتح أندرويد أوتو"))
    }

    @Test fun carWindowsAndFreeQuestionsAreNotCommands() {
        assertNull(VoiceCommandRouter.match("أغلق النافذة"))
        assertNull(VoiceCommandRouter.match("ما فائدة السكر"))
    }

    @Test fun closeMessagesOnlyForCloseIntents() {
        assertEquals("تم إغلاق الراديو.", VoiceCommandRouter.closeMessage(VoiceIntent.CLOSE_RADIO))
        assertNull(VoiceCommandRouter.closeMessage(VoiceIntent.RADIO))
        assertNull(VoiceCommandRouter.closeMessage(null))
    }
}
