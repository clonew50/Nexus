# دليل المساهمة في Nexus

Nexus مشروع مفتوح لمراسلة ندّية بلا خوادم على Android. المساهمة مرحَّب بها في الكود والمواصفة والاختبارات والتوثيق. هذا الملف يحدّد قواعد العمل المشترك.

## 1. الفروع (Branches)

- `main` هو الفرع المستقرّ؛ لا يُدفع إليه مباشرةً.
- يتم العمل على فروع قصيرة العمر:
  - `feat/<slug>` — ميزة جديدة (مثال: `feat-file-chunking`).
  - `fix/<slug>` — إصلاح خلل.
  - `sec/<slug>` — تغييرات أمنية أو تحديثات docs/SECURITY.md.
  - `refactor/<slug>`، `perf/<slug>`، `docs/<slug>`، `test/<slug>` — بحسب السياق.
- فرع الميزة يُبنى من آخر `main`، ويجب أن يندمج (rebase) قبل فتح PR طويل.

## 2. طلبات الدمج (Pull Requests)

- عنوان وصفي، ووصف يذكر: المشكلة، الحل، أقسام الكود المتأثرة (`core/`, `app/`, `protocol/`, `docs/`).
- PR واحد = تغيير منطقي واحد. لا تجمع بين ميزة وإصلاح عارض.
- لا PR يُدمج إن فشلت `./gradlew :core:jvmTest` أو `./gradlew :app:assembleDebug`.
- أذكر الاختبارات التي أُجريت فعليًا في الوصف (وحدة / جهاز / لا شيء بأثر على ما).
- أي تغيير مرئي في المواصفة (`protocol/`) يجب أن يذكر رقم الملف/القسم المتغيّر.

## 3. اصطلاحات الـ Commits

نستخدم Conventional Commits مع نطاق (scope) من الوحدات:

```
feat(core): add per-direction message counters to E2E envelope
fix(app): reconnect NSD browse after network change
docs(security): clarify backup PBKDF2 iterations
test(core): cover outbox exponential backoff
refactor(app): extract ConnectionManager session states
```

- الأنواع: `feat`, `fix`, `perf`, `refactor`, `test`, `docs`, `build`, `chore`.
- النطاقات: `core`, `app`, `protocol`, `docs`, `tests`, `build`.
- الرسالة تصرّح بالمشكلة/النتيجة، لا بأسماء الملفات فقط.
- لا تُلمِّح إلى تغيير تشفيري دون ذكر القيمة/المعامل المتغيّر (مثل عدد دورات HKDF أو العدّادات).

## 4. نمط الكود

- Kotlin الرسمي: `kotlin.code.style=official` (مثبّت في `android/gradle.properties`)؛ لا override محلي.
- `:core` Kotlin/JVM خالص: لا imports أندرويد إطلاقًا، لا Room، لا Context — المسؤوليات (crypto, identity, protocol, outbox) دوال/كلاسات نقية قابلة للاختبار بـ JUnit4.
- `:app` يحتوي كل ما هو أندرويدي: Keystore، Room، TCP، NSD، Compose، foreground service.
- لا `!!`؛ استخدام `Result`/sealed types للأخطاء؛ لا blocking calls في main thread.
- أسماء صريحة، دوال قصيرة، تعليقات تشرح "لماذا" لا "ماذا".

## 5. قاعدة المراجع الثاني لأي تغيير يمسّ التشفير أو البروتوكول

- أي PR يمسّ `:core` (crypto / identity / protocol / outbox) أو أي ملف في `protocol/` يتطلب **مراجعًا ثانيًا على الأقل** (code owner) غير كاتبه، ومراجعة يدوية صريحة للتشفير.
- التزامات قبل الدمج لتلك التغييرات:
  - التأكد من عدم وجود "custom crypto": فقط Ed25519 / X25519 / ChaCha20-Poly1305 / SHA-256 / HKDF-SHA256 / PBKDF2 (بـ BouncyCastle) بحسب المواصفة.
  - أي تغيير على معاملات (صيغة PeerID، عدد دورات PBKDF2، تركيبات DH في المصافحة، العدّادات، تنسيق الإطارات) يجب أن يُحدّث فيه `protocol/` و`docs/SECURITY.md` معًا، ويُضاف اختبار وحدة يثبّت السلوك الجديد.
  - أي تغيير في توليد/تخزين/استيراد المفاتيح يجب أن يُحدّث `docs/SECURITY.md` (دورة حياة المفاتيح) و`docs/PRIVACY.md` إن لزم.
- القاعدة تسري على المسار الساخن (hot path) وعلى أي كود جديد يعمل بالتشفير.

## 6. تشغيل الاختبارات

```bash
cd android
./gradlew :core:jvmTest      # اختبارات الوحدة (JUnit4 في :core)
./gradlew :app:assembleDebug # تأكيد أن التطبيق يبني
```

## 7. القضايا (Issues) — تلميحات للقالب

عند فتح issue أرفق:

1. النوع: bug / feature / security-question / docs.
2. الخطوات لإعادة الإنتاج (بالترقيم).
3. الجهاز وطرازه وإصدار Android، والوضع (ACTIVE/BACKGROUND/...).
4. السلوك المتوقّع مقابل الفعلي.
5. السجلات ذات الصلة (بدون مفاتيح خاصة ولا بذور ولا باسورد — انظر SECURITY.md).

## 8. تقارير الثغرات

لا تُفتح issues عامة لثغرات أمنية. اتبع [SECURITY.md](SECURITY.md) للإبلاغ الخاص.

## 9. سلوك عام

نقاش تقني محترم، لا تصيّد شخصي، ولا طلبات دمج ترويجية. أولوية المشروع: بناء بروتوكول صحيح ومفيد فعليًا، لا أنيق فقط.