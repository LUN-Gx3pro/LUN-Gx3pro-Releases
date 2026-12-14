# LUN-Gx3pro (`com.lun.gx3pro`)

**واجهة قيادة ذكية وتشغيل Android Auto لشاشات السيارات التي تدعم CarbitLink / EasyConnection / QDLink (لاسلكياً عبر Wi-Fi Direct أو عبر كابل USB) دون الحاجة لأي قطعة خارجية.**

**Android Auto & Smart Car Dashboard for head units using CarbitLink / EasyConnection / QDLink — wirelessly or over USB, with no extra dongle.**

---

## المطورون الأصليون والرخصة (Credits & GPL-3.0 License)

هذا المشروع (**LUN-Gx3pro**) هو نسخة معدّلة ومطوّرة (Fork) مبنية على العمل مفتوح المصدر:
- [**osnmoh007/X3Pro**](https://github.com/osnmoh007/X3Pro)
- والمبني بدوره على [**JObersi10/CarAALink**](https://github.com/JObersi10/CarAALink) ومكتبة [**opencardev/aasdk**](https://github.com/opencardev/aasdk)

يلتزم المشروع التزاماً كاملاً برخصة **GNU General Public License v3.0 (GPL-3.0)** — راجع ملف [`LICENSE`](LICENSE). وبصفته عملاً مشتقاً، يظل الكود المصدري متاحاً للعامة تحت نفس الرخصة، ويُرحَّب بأي مساهمات أو تعديلات مع الإبقاء على إشعارات الحقوق والرخصة الأصلية.

- **المستودع العام للكود المصدري (Public Source):** https://github.com/LUN-Gx3pro/LUN-Gx3pro-Releases
- **الإصدارات الرسمية الموقّعة (Official Releases):** https://github.com/LUN-Gx3pro/LUN-Gx3pro-Releases/releases/latest

---

## أبرز الإضافات والميزات في LUN-Gx3pro

- **معالج الإعداد الأولي التفاعلي (`OnboardingActivity`):**
  - اختيار نوع السيارة (`Geely GX3 Pro`، `Livan X3 Pro`، `Coolray`، `SuperMax`)، ونوع علبة السرعات (`CVT` أو يدوية).
  - تخصيص اسم هوية يظهر مدمجاً أعلى منتصف شاشة السيارة، واختيار الثيم واللون والخلفية وتبديل الأيقونات الظاهرة.
- **عداد سرعة مخصص لسيارات CVT (`CvtDashboardPresentation`):**
  - شاشة عداد سرعة واسعة (`0–220 km/h`) مع قراءات `OBD-II` الفورية (`RPM`، حرارة المحرك، حمل الدعسة، البطارية) ومؤشر `P R N D S`.
- **شاشة هاتف مبسطة (`HomeScreen`):**
  - زر اتصال مركزي مع حالة الاتصال ومؤشرات البلوتوث والواي فاي والموقع، وقائمة الإعدادات مع معاينة شاشة السيارة.
- **تطبيقات وخدمات مدمجة لشاشة السيارة:**
  - **القرآن الكريم** (شبكة واضحة من عمودين × 4 صفوف، المفضلة، والتشغيل في الخلفية)، **مواقيت الصلاة**، **الإذاعة المباشرة**، **YouTube** و**YouTube Music**، **Drama Live**، **قراءات السيارة OBD-II (للقراءة فقط)**، و**مساعد Gemini الصوتي**.
- **نظام خلفيات متعددة:** 3 خلفيات مدمجة بدقة `21:9` مع إمكانية إضافة صور من الهاتف.

---

## متطلبات التشغيل والإعداد (Setup)

1. هاتف Android 10 فأعلى مزوّد بتطبيق Android Auto، وشاشة سيارة تدعم CarbitLink / EasyConnection / QDLink.
2. منح الصلاحيات المطلوبة عبر معالج الإعداد الأولي (الإشعارات، الموقع، إمكانية الوصول، واستثناء البطارية).
3. تفعيل وضع المطوّرين في Android Auto (النقر 10 مرات على **الإصدار / Version**) وتشغيل **Start head unit server**.
4. الربط عبر كابل USB أو لاسلكياً عبر Wi-Fi Direct.

---

## البناء من المصدر (Building from Source)

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

---

## الأمان والخصوصية (Security & Privacy)

- **العمل المحلي (Zero Data Collection):** لا يجمع التطبيق أي بيانات شخصية أو موقعية ولا يحتوي على إعلانات. راجع [`PRIVACY_POLICY.md`](PRIVACY_POLICY.md).
- **فحص OBD-II للقراءة فقط (`Read-Only`):** لا يرسل أي أوامر كتابة أو تعديل لوحدات السيارة (`ECU` / `BCM`).
- **حماية التوقيع:** يتحقق `AppIntegrityGuard` عند التشغيل من بصمة شهادة التوقيع (`SHA-256`).
- **إخلاء المسؤولية:** `LUN-Gx3pro` مشروع مستقل من طرف ثالث ولا يتبع لشركات Geely أو Livan أو Google.

## الخدمات الخارجية الاختيارية
لا يجمع التطبيق بيانات على خوادم خاصة، وعند تفعيل الميزات المتصلة بالإنترنت يتواصل مباشرةً مع: `Open-Meteo` (الطقس)، `Google Gemini API` (المساعد الصوتي)، `radio-browser.info` و`flagcdn.com` (الإذاعة)، `mp3quran.net` (القرآن)، `GitHub` (التحديثات والثيمات)، و`YouTube / YouTube Music` و`Drama Live`.
