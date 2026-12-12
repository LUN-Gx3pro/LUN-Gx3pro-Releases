package app.x3pro.video

import android.content.Context
import app.x3pro.i18n.AppLanguage

/**
 * Authentic du'as from the Qur'an and Sunnah (as collected in Hisn al-Muslim),
 * rotated on the car home screen one per minute. Travel/leaving-home ones
 * come first since this is shown in a car. Kept short enough to read at a
 * glance; [source] is the hadith reference, for the record.
 */
internal data class SunnahDua(val ar: String, val en: String, val fr: String, val source: String) {
    fun translation(context: Context): String = if (AppLanguage.current(context) == "fr") fr else en
}

internal val SUNNAH_DUAS = listOf(
    SunnahDua(
        "سُبْحَانَ الَّذِي سَخَّرَ لَنَا هَذَا وَمَا كُنَّا لَهُ مُقْرِنِينَ، وَإِنَّا إِلَى رَبِّنَا لَمُنْقَلِبُونَ",
        "Glory be to the One who has subjected this to us, for we could never have done it ourselves. And to our Lord we will surely return.",
        "Gloire à Celui qui nous a soumis ceci, alors que nous n'étions pas capables de le dominer. Et c'est vers notre Seigneur que nous retournerons.",
        "Muslim 1342",
    ),
    SunnahDua(
        "اللَّهُمَّ إِنَّا نَسْأَلُكَ فِي سَفَرِنَا هَذَا الْبِرَّ وَالتَّقْوَى، وَمِنَ الْعَمَلِ مَا تَرْضَى",
        "O Allah, we ask You on this journey of ours for righteousness and piety, and for deeds that please You.",
        "Ô Allah, nous Te demandons, dans ce voyage, la bonté et la piété, et des œuvres qui Te plaisent.",
        "Muslim 1342",
    ),
    SunnahDua(
        "اللَّهُمَّ هَوِّنْ عَلَيْنَا سَفَرَنَا هَذَا وَاطْوِ عَنَّا بُعْدَهُ",
        "O Allah, make this journey easy for us and shorten its distance for us.",
        "Ô Allah, facilite-nous ce voyage et raccourcis-nous sa distance.",
        "Muslim 1342",
    ),
    SunnahDua(
        "اللَّهُمَّ أَنْتَ الصَّاحِبُ فِي السَّفَرِ، وَالْخَلِيفَةُ فِي الْأَهْلِ",
        "O Allah, You are the Companion on the journey and the Guardian of the family.",
        "Ô Allah, Tu es le Compagnon du voyage et Celui qui veille sur la famille.",
        "Muslim 1342",
    ),
    SunnahDua(
        "بِسْمِ اللَّهِ، تَوَكَّلْتُ عَلَى اللَّهِ، وَلَا حَوْلَ وَلَا قُوَّةَ إِلَّا بِاللَّهِ",
        "In the name of Allah, I place my trust in Allah, and there is no power and no strength except with Allah.",
        "Au nom d'Allah, je place ma confiance en Allah, et il n'y a de force ni de puissance qu'en Allah.",
        "Abu Dawud 5095, At-Tirmidhi 3426",
    ),
    SunnahDua(
        "رَبَّنَا آتِنَا فِي الدُّنْيَا حَسَنَةً وَفِي الْآخِرَةِ حَسَنَةً وَقِنَا عَذَابَ النَّارِ",
        "Our Lord, give us good in this world and good in the Hereafter, and protect us from the punishment of the Fire.",
        "Notre Seigneur, accorde-nous une belle part ici-bas et une belle part dans l'au-delà, et préserve-nous du châtiment du Feu.",
        "Al-Bukhari 6389, Muslim 2690",
    ),
    SunnahDua(
        "اللَّهُمَّ إِنِّي أَسْأَلُكَ الْهُدَى وَالتُّقَى وَالْعَفَافَ وَالْغِنَى",
        "O Allah, I ask You for guidance, piety, chastity and self-sufficiency.",
        "Ô Allah, je Te demande la guidée, la piété, la chasteté et la suffisance.",
        "Muslim 2721",
    ),
    SunnahDua(
        "يَا مُقَلِّبَ الْقُلُوبِ ثَبِّتْ قَلْبِي عَلَى دِينِكَ",
        "O Turner of hearts, keep my heart firm upon Your religion.",
        "Ô Toi qui retournes les cœurs, affermis mon cœur sur Ta religion.",
        "At-Tirmidhi 3522",
    ),
    SunnahDua(
        "اللَّهُمَّ إِنَّكَ عَفُوٌّ تُحِبُّ الْعَفْوَ فَاعْفُ عَنِّي",
        "O Allah, You are Pardoning and You love to pardon, so pardon me.",
        "Ô Allah, Tu es Celui qui pardonne et Tu aimes le pardon, alors pardonne-moi.",
        "At-Tirmidhi 3513",
    ),
    SunnahDua(
        "اللَّهُمَّ أَعِنِّي عَلَى ذِكْرِكَ وَشُكْرِكَ وَحُسْنِ عِبَادَتِكَ",
        "O Allah, help me to remember You, to thank You, and to worship You well.",
        "Ô Allah, aide-moi à T'invoquer, à Te remercier et à bien T'adorer.",
        "Abu Dawud 1522, An-Nasa'i 1303",
    ),
    SunnahDua(
        "لَا إِلَهَ إِلَّا أَنْتَ سُبْحَانَكَ إِنِّي كُنْتُ مِنَ الظَّالِمِينَ",
        "There is no god but You, glory be to You; I have been among the wrongdoers.",
        "Il n'y a de divinité que Toi, gloire à Toi ; j'ai été parmi les injustes.",
        "At-Tirmidhi 3505",
    ),
    SunnahDua(
        "اللَّهُمَّ اغْفِرْ لِي، وَارْحَمْنِي، وَاهْدِنِي، وَعَافِنِي، وَارْزُقْنِي",
        "O Allah, forgive me, have mercy on me, guide me, grant me well-being and provide for me.",
        "Ô Allah, pardonne-moi, fais-moi miséricorde, guide-moi, préserve-moi et accorde-moi ma subsistance.",
        "Muslim 2697",
    ),
    SunnahDua(
        "رَبِّ اغْفِرْ لِي وَتُبْ عَلَيَّ، إِنَّكَ أَنْتَ التَّوَّابُ الرَّحِيمُ",
        "My Lord, forgive me and accept my repentance; You are the Accepter of repentance, the Most Merciful.",
        "Mon Seigneur, pardonne-moi et accepte mon repentir ; Tu es Celui qui accepte le repentir, le Très Miséricordieux.",
        "Abu Dawud 1516",
    ),
    SunnahDua(
        "اللَّهُمَّ إِنِّي أَسْأَلُكَ الْعَافِيَةَ فِي الدُّنْيَا وَالْآخِرَةِ",
        "O Allah, I ask You for well-being in this world and in the Hereafter.",
        "Ô Allah, je Te demande la préservation ici-bas et dans l'au-delà.",
        "Abu Dawud 5074, Ibn Majah 3871",
    ),
    SunnahDua(
        "اللَّهُمَّ إِنِّي أَعُوذُ بِكَ مِنَ الْهَمِّ وَالْحَزَنِ، وَالْعَجْزِ وَالْكَسَلِ، وَالْبُخْلِ وَالْجُبْنِ، وَضَلَعِ الدَّيْنِ وَغَلَبَةِ الرِّجَالِ",
        "O Allah, I seek refuge in You from worry and grief, weakness and laziness, miserliness and cowardice, the burden of debt and being overpowered by men.",
        "Ô Allah, je cherche refuge auprès de Toi contre le souci et la tristesse, l'incapacité et la paresse, l'avarice et la lâcheté, le poids des dettes et la domination des hommes.",
        "Al-Bukhari 6369",
    ),
    SunnahDua(
        "بِسْمِ اللَّهِ الَّذِي لَا يَضُرُّ مَعَ اسْمِهِ شَيْءٌ فِي الْأَرْضِ وَلَا فِي السَّمَاءِ وَهُوَ السَّمِيعُ الْعَلِيمُ",
        "In the name of Allah, with whose name nothing on earth or in the heavens can cause harm, and He is the All-Hearing, the All-Knowing.",
        "Au nom d'Allah, avec le nom de qui rien sur terre ni dans le ciel ne peut nuire, et Il est l'Audient, l'Omniscient.",
        "Abu Dawud 5088, At-Tirmidhi 3388",
    ),
    SunnahDua(
        "أَعُوذُ بِكَلِمَاتِ اللَّهِ التَّامَّاتِ مِنْ شَرِّ مَا خَلَقَ",
        "I seek refuge in the perfect words of Allah from the evil of what He has created.",
        "Je cherche refuge dans les paroles parfaites d'Allah contre le mal de ce qu'Il a créé.",
        "Muslim 2708",
    ),
    SunnahDua(
        "رَضِيتُ بِاللَّهِ رَبًّا، وَبِمُحَمَّدٍ رَسُولًا، وَبِالْإِسْلَامِ دِينًا",
        "I am pleased with Allah as my Lord, with Muhammad as Messenger, and with Islam as my religion.",
        "Je suis satisfait d'Allah comme Seigneur, de Muhammad comme Messager et de l'islam comme religion.",
        "Muslim 386",
    ),
    SunnahDua(
        "سُبْحَانَ اللَّهِ وَبِحَمْدِهِ، سُبْحَانَ اللَّهِ الْعَظِيمِ",
        "Glory be to Allah and praise be to Him; glory be to Allah, the Almighty.",
        "Gloire et louange à Allah ; gloire à Allah, l'Immense.",
        "Al-Bukhari 6406, Muslim 2694",
    ),
    SunnahDua(
        "سُبْحَانَ اللَّهِ، وَالْحَمْدُ لِلَّهِ، وَلَا إِلَهَ إِلَّا اللَّهُ، وَاللَّهُ أَكْبَرُ",
        "Glory be to Allah, praise be to Allah, there is no god but Allah, and Allah is the Greatest.",
        "Gloire à Allah, louange à Allah, il n'y a de divinité qu'Allah, et Allah est le Plus Grand.",
        "Muslim 2137",
    ),
    SunnahDua(
        "لَا حَوْلَ وَلَا قُوَّةَ إِلَّا بِاللَّهِ",
        "There is no power and no strength except with Allah.",
        "Il n'y a de force ni de puissance qu'en Allah.",
        "Al-Bukhari 4205, Muslim 2704",
    ),
    SunnahDua(
        "آيِبُونَ تَائِبُونَ عَابِدُونَ لِرَبِّنَا حَامِدُونَ",
        "Returning, repenting, worshipping, and praising our Lord.",
        "De retour, repentants, adorateurs, et louant notre Seigneur.",
        "Al-Bukhari 1797, Muslim 1342",
    ),
)

/** How long a du'a stays up before the next one comes on by itself. */
internal const val SUNNAH_DUA_INTERVAL_MS = 60_000L

/** Where to start in [SUNNAH_DUAS]: follows the wall-clock minute, so a rebuilt screen doesn't restart at the first one. */
internal fun initialSunnahDuaIndex(nowMs: Long = System.currentTimeMillis()): Int =
    ((nowMs / SUNNAH_DUA_INTERVAL_MS) % SUNNAH_DUAS.size).toInt()
