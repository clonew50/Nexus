# ROADMAP — خطة التطوير وحالتها

هذا الملف يربط مراحل الخطة الأصلية (16 مرحلة) بحالة الكود في هذا المستودع (الإصدار `0.1.0-mvp`، versionCode 1).

الحالات المستخدمة:
- **DONE** — الكود منفَّذ في هذا المستودع ويجتاز اختباراته.
- **PARTIAL** — نطاق MVP منفَّذ فقط، وبقيّة النطاق مؤجَّل.
- **PLANNED** — غير منفَّذ بعد.

## جدول المراحل (16)

| # | المرحلة | الحالة | أين هو منفَّذ / ما يتبقّى |
|---|---------|--------|--------------------------|
| 1 | foundation — الأساس وهيكل المشروع | DONE | `android/settings.gradle.kts`، `libs.versions.toml`، Gradle 8.9، Kotlin 2.0.21، AGP 8.7.3، الوحدتان `:core` و `:app`، minSdk 26 / targetSdk 35 / compileSdk 36، JDK 17 |
| 2 | identity — الهوية | DONE | `:core` identity: توليد Ed25519 (بذرة 32 بایت ملتفّة بـ AES-GCM بمفتاح Android Keystore) + X25519 طويل الأمد، وحساب PeerID = `nexus:peer:` + 50 حرفًا base36 لـ SHA-256(ed25519Pub || x25519Pub) |
| 3 | direct-connection testing — اختبار الاتصال المباشر | DONE | TCP transport في `:app` + NSD؛ مُتحقَّق منه على نفس الشبكة المحلية (انظر قيود CGNAT في "القيود المعروفة") |
| 4 | protocol — مواصفة البروتوكول | DONE | `:core` protocol (إطارات، مصافحة، ترويسات) ومواصفة `protocol/` |
| 5 | crypto — طبقة التشفير | DONE | `:core` crypto: Ed25519 / X25519 / ChaCha20-Poly1305 / SHA-256 / HKDF-SHA256 / PBKDF2-HMAC-SHA256، مصافحة نقل مستوحاة من Noise-XX، E2E لكل محادثة. لا تشفير مخصص أبدًا |
| 6 | messaging — المراسلة النصية | DONE | `:core` protocol + `:app` MessagePipeline: إرسال/استقبال، ACK، توقيع Ed25519 على كل رسالة، عدّادات لكل اتجاه |
| 7 | local DB — قاعدة البيانات المحلية | DONE | Room 2.6.1 (KSP) في `:app`: هويات، رسائل، جهات اتصال، طابور outbox |
| 8 | discovery/friends UI — الاكتشاف وواجهة الأصدقاء | DONE | NSD `_nexus._tcp.`، QR `nexus://i/<base64url>`، إدخال يدوي، safety number (أول 16 hex bits من SHA-256 للمعرّفين)، واجهات Compose |
| 9 | background work — العمل في الخلفية | DONE | foreground service + أوضاع ACTIVE / BACKGROUND / BATTERY_SAVER / OFFLINE مع احترام قيود Android 12+/14+/15+/16 (انظر docs/ARCHITECTURE.md) |
| 10 | security hardening — تحصين الأمان | PARTIAL | نطاق MVP مكتمل: عدم تخزين مفاتيح خاصة بشكل صريح، التحقق من كل توقيع، حماية replay عبر العدّادات، تلافي الانتحال عبر QR + safety number. الباقي (تدقيق خارجي، مراجعة شاملة) مؤجَّل |
| 11 | testing — الاختبار | PARTIAL | اختبارات JVM في `:core` بـ JUnit4 منفَّذة؛ مصفوفة الأجهزة والشبكة مخطّطة في `tests/` (انظر docs/TESTING.md) |
| 12 | groups — المجموعات | PLANNED | post-MVP: يحتاج مخطط مفاتيح جماعي (sender keys) وتوجيه جماعي فوق نفس الجلسات |
| 13 | file transfer — نقل الملفات | PLANNED | post-MVP: تقسيم الملف إلى قطع مشفّرة بـ ChaCha20-Poly1305 فوق الجلسة القائمة مع ACK لكل جزء |
| 14 | calls — المكالمات الصوتية/المراثية | PLANNED | post-MVP: قناة وسائط وترميز؛ بلا أي خادم وسائط خارجي |
| 15 | DHT — DHT/Kademlia وتفسير أسماء المستخدمين | PLANNED | post-MVP (phase 2): حلّ username resolution؛ حتى ذلك الحين تبقى مشكلة name squatting غير محلولة |
| 16 | distribution — التوقيع والتوزيع | PLANNED | توقيع APK بمفتاح الإصدار، F-Droid / sideload؛ بلا خدمات توزيع سحابية |

## قائمة تحقّق MVP (v0.1.0) — مطابقة تامة

- [x] **1. إنشاء هوية** — توليد بذرة Ed25519 (+ X25519) وتخزينها ملفوفة بمفتاح Android Keystore (AES-GCM).
- [x] **2. إنشاء PeerID** — `nexus:peer:` + 50 حرفًا base36 لـ SHA-256(ed25519Pub || x25519Pub).
- [x] **3. إضافة صديق عبر QR** — مسح `nexus://i/<base64url>` يثبّت هوية الطرف ونقطة طرفية أولى.
- [x] **4. اتصال مباشر** — فتح TCP نحو الطرف بعد الاكتشاف عبر NSD أو المسح اليدوي/QR.
- [x] **5. تشفير النقل** — مصافحة مستوحاة من Noise-XX: مفاتيح جلسة عبر HKDF-SHA256 فوق ee/es/se مع salt للنسخة الحوارية، ثم تشفير الحمولة بـ ChaCha20-Poly1305.
- [x] **6. إرسال نص** — توقيع Ed25519 + تشفير E2E + إطار نقل + طابور outbox مع ACK.
- [x] **7. استقبال نص** — فك تشفير النقل، التحقق من التوقيع والعدّادات (replay)، فك E2E، تخزين في Room.
- [x] **8. الحفظ المحلي** — كل المحتوى محلي في Room؛ لا نسخة على أي طرف ثالث.
- [x] **9. إعادة الاتصال بعد الانقطاع** — تخزين حالة الجلسة وإعادة المحاولة بـ exponential backoff، وتدوير ratchet عند epoch الجلسة الجديدة.

## الأولويات بعد MVP

1. إكمال PARTIAL: اختبارات الأجهزة/الشبكة (`tests/`) وتقوية رسائل الأخطاء عند CGNAT.
2. file transfer (أكبر فائدة مباشرة للمستخدم).
3. security hardening الموسّع + مراجعة خارجية للبروتوكول.
4. groups، ثم calls.
5. DHT/Kademlia وحل username resolution (phase 2).

## القيود المعروفة

- **لا relay ولا وسيط، بالتصميم**: لا خوادم STUN/TURN ولا أي وسيط. الاتصال المباشر أفضل-محاولة (best-effort)، والفشل يُقبل صراحةً بدل تمريره عبر طرف ثالث.
- **إخفاق CGNAT**: الأجهزة خلف NAT المزدوج ( cellular/CGNAT) قد لا تقبل اتصالات واردة، وحينها يعمل الاتصال فقط عند وجود مسار مباشر فعلي.
- **نظراء غير متصلين**: لا خوادم تحتفظ بالرسائل؛ الرسائل تبقى في طابور مُرسل الجهاز وتُعاد المحاولة حتى يتصل الطرف.
- **قيود البطارية/نظام التشغيل**: قيود foreground service و Doze وحصص المهام المجدولة (Android 12+/14+/15+/16) تحدّ من الاستمرارية؛ أوضاع المشاركة تتسامح مع التأجيل (انظر docs/ARCHITECTURE.md).
- **DHT مؤجَّل**: لا اكتشاف خارج الشبكة المحلية في v0.1؛ Bootstrap عبر QR/NSD فقط.
- **name squatting غير محلول**: اسم المستخدم (`^[a-z0-9][a-z0-9_]{2,23}$`) هو عنوان عرض فقط (display-only)؛ الهوية هي PeerID. لا توجد سلطة أسماء مركزية، فحتى إدخال DHT لا يُلغي الاحتيال عبر الأسماء — ذلك موضوع موثّق في protocol/ كمسألة مفتوحة.