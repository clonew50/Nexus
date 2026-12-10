# ARCHITECTURE — معمارية Nexus

## 1. الوحدات (Modules)

مشروع Gradle واحد تحت `android/`:

```
android/
├── settings.gradle.kts          # include(":core"), include(":app")
├── core/                        # Kotlin/JVM خالص — package network.nexus.core
│   ├── crypto/                  # Ed25519, X25519, ChaCha20-Poly1305, SHA-256, HKDF, PBKDF2 (BouncyCastle)
│   ├── identity/                # توليد الهوية، PeerID، سياسة أسماء المستخدمين
│   ├── protocol/                # إطارات، مصافحة، ترويسات الرسائل، عدّادات
│   └── outbox/                  # منطق الطابور وإعادة المحاولة (exponential backoff) — منطق نقي
└── app/                         # تطبيق Android — package com.nexus.android
    ├── ui/                      # Jetpack Compose (BOM 2024.10.01) + ViewModels
    ├── data/                    # Room (KSP): entities + DAOs + repository
    ├── net/                     # TCP transport، عميل/خادم الجلسة، NSD (`_nexus._tcp.`)
    ├── service/                 # foreground service + أوضاع المشاركة
    └── keys/                    # Android Keystore (تغليف AES-GCM للبذرة)
```

- **`:core` وحدة JVM خالصة**: لا Android SDK، لا Room، لا Context — قابلة للاختبار الكامل بـ JUnit4 (`:core:jvmTest`).
- **`:app` تحتوي كل تكامل النظام**: Keystore، تخزين Room، شبكات TCP، NSD، Compose، خدمة أمامية.
- التبعية باتجاه واحد: `:app` → `:core`؛ لا عكس.

## 2. مخطط الطبقات (Layering)

```
┌───────────────────────────────────────────────────────────────────────┐
│ :app (Android, com.nexus.android)                                     │
│                                                                       │
│  ┌─────────────────┐   ┌────────────────────┐   ┌─────────────────┐   │
│  │ UI (Compose)    │   │ IdentityRepository │   │ ConnectionManager│  │
│  │ + ViewModel     │──▶│ - load/create      │──▶│ - session states │  │
│  │ - conversations │   │ - sign()           │   │ - dial/listen    │  │
│  │ - add friend QR │   │ - identity()       │   │ - endpoints      │  │
│  │ - net stats     │   └────────┬───────────┘   └───┬──────────┬───┘  │
│  └────────┬────────┘            │ keys               │ frames   │ TCP  │
│           │                     │ Keystore AES-GCM   │          │      │
│  ┌────────▼─────────────────────▼───┐   ┌────────────▼───┐      │      │
│  │ MessagePipeline (app orchestration)│   │ Room DB (local) │      │      │
│  └────────┬─────────────────────┬─────┘   └────────────────┘      │      │
│           │ encode/sign/encrypt│ persist│                         │      │
└───────────┼────────────────────┼────────┼─────────────────────────┼──────┘
            ▼ API only           ▼        ▼                         ▼
┌───────────┼────────────────────┼────────┼─────────────────────────┼──────┐
│ :core (network.nexus.core, pure JVM)                               │      │
│   identity/ ── crypto/ ── protocol/ ── outbox/                      │      │
└───────────────────────────────────────────────────────────────────┘      │
```

## 3. تدفّق البيانات (Data flow)

### إرسال رسالة (send)

1. UI: يُنشئ المستخدم رسالة نصية → ViewModel → `MessagePipeline.send(...)`.
2. `:core.protocol`: تسلسل المحتوى → بناء envelope للتطبيق → توقيع Ed25519 → تشفير E2E (سلسلة المفاتيح السرّية-للامام للمحادثة، عدّاد الاتجاه الحالي).
3. persistence: حفظ الرسالة محليًا بحالة `QUEUED` في Room (outbox) قبل أي محاولة شبكة.
4. `ConnectionManager`: اختيار نقطة طرفية معروفة للطرف (من سجل الجهة/QR/NSD)، فتح TCP إن لم تكن جلسة قائمة.
5. المصافحة (مستوحاة من Noise-XX) → مفاتيح جلسة عبر HKDF-SHA256 (ee/es/se + salt النسخة الحوارية) إن لم يكن الاتصال جاهزًا.
6. تغليف الإطار بتشفير النقل (ChaCha20-Poly1305) → إرسال على المقبس.
7. عند ورود ACK: تحديث الحالة من `QUEUED` إلى `SENT`، إزالة من جدول المحاولات.
8. الفشل (إغلاق/مهلة): إعادة الجدولة بـ exponential backoff من `outbox`، والرسالة تبقى محليًا فقط.

### استلام رسالة (receive)

1. واردة على مقبس TCP (خدمة/اتصال قائم) → فك تشفير النقل بمفاتيح الجلسة.
2. `:core.protocol`: فك تغليف الإطار → التحقق من توقيع Ed25519 مقابل مفتاح هوية الطرف → رفض أي replay (nonce/عدّاد الجلسة).
3. فك تشفير E2E بسلسلة مفاتيح الاتجاه المقابل → تقدّم ratchet.
4. تخزين في Room (حالة `RECEIVED`) + إشعار/تحديث UI.
5. إرسال ACK موقّع للنظير على نفس الجلسة.

### إعادة الاتصال بعد انقطاع (reconnect)

1. كشف فقدان الجلسة (إغلاق المقبس/انقطاع) → إبقاء حالة المحادثة.
2. عند إعادة الاتصال: مصافحة جديدة (عصر جلسة جديد) → تدوير ratchet على مستوى التطبيق.
3. `outbox` يمسح الطابور المعلّق بـ exponential backoff حتى اكتمال التسليم؛ لا فقد رسائل بسبب انقطاع عابر.

## 4. مخطط المكوّنات (Components)

```
┌─────────────────────────────────────────────────────────────────────┐
│ IdentityRepository  (app + :core.identity + :core.crypto)            │
│  · createIdentity() -> Ed25519 seed(32B) + X25519 LT key wrapped     │
│  · peerId() -> nexus:peer:<base36-50(SHA256(ed25519Pub||x25519Pub))> │
│  · sign(payload) / publicIdentity()                                 │
│  · Keystore wrap/unwrap via AES-GCM                                 │
└───────────────┬─────────────────────────────────────────────────────┘
                │ keys / signatures
┌───────────────▼──────────────────────┐        ┌────────────────────┐
│ MessagePipeline (app + :core.protocol)│        │ OutboxWorker       │
│  · build envelope -> sign -> E2E enc  │◀──────▶│  · exponential     │
│  · verify signature -> replay check  │ queue  │    backoff         │
│  · E2E dec -> ratchet advance        │        │  · flush on ACK    │
└───────────────┬──────────────────────┘        └────────────────────┘
                │ frames                            │ lifecycle
┌───────────────▼──────────────────────┐        ┌────────────────────┐
│ ConnectionManager (app/net)           │◀──────▶│ NsdHelper          │
│  · states: IDLE, HANDSHAKING, SECURE  │ resolve│  · browse/discover │
│  · dial(endpoint) / accept(socket)    │        │    _nexus._tcp.    │
│  · session keys, epoch, rekey         │        └────────────────────┘
│  · transport encrypt/decrypt (AEAD)   │
└───────────────┬──────────────────────┘
                │ sockets
┌───────────────▼──────────────────────┐        ┌────────────────────┐
│ Room (local only): identities, peers, │        │ ParticipationMode  │
│ messages, outbox, sessions            │        │  ACTIVE/BACKGROUND │
└───────────────────────────────────────┘        │  BATTERY_SAVER/    │
                                                  │  OFFLINE           │
                                                  └────────────────────┘
```

## 5. قيود تنفيذ الخلفية على Android وكيف تحترمها أوضاع المشاركة

| القيد (حسب إصدار النظام) | الأثر | كيف يتعامل Nexus |
|---|---|---|
| **Android 12+ (API 31)**: منع تشغيل foreground service من الخلفية غالبًا؛ قدرة المستخدم على تقييد نشاط الخلفية للتطبيق | لا يمكن ضمان استمرار الجلسات بلا خدمة أمامية مرئية | بدء الخدمة فقط عند تفاعل مستخدم صريح (فتح/إجراء في الواجهة) أو من الاستثناءات المصرّح بها (مثل BOOT_COMPLETED)؛ إن قيّد المستخدم الخلفية ينتقل التطبيق تلقائيًا إلى سلوك BATTERY_SAVER/OFFLINE |
| **Android 14+ (API 34)**: إلزام إعلان نوع foreground service وصلاحياته المطابقة | خدمة بلا نوع موصوف = فشل/رفض | الخدمة أمامية مُعلنة نوعها (`connectedDevice`/`dataSync`) مع صلاحية `FOREGROUND_SERVICE_*` المطابقة والاستخدام الفعلي فقط |
| **Android 15+ (API 35)**: قيود إضافية على بدء الخدمة من الخلفية وحدود زمنية لبعض الأنواع؛ تشديد Doze | استمرارية الجلسات الطويلة غير مضمونة | العمل المؤجَّل عبر آليات النظام (WorkManager/JobScheduler) بأفضل-محاولة، وإعادة تأسيس الجلسة عند عودة الشبكة |
| **Android 16+ (API 36)**: حدود أقصر على المهام المجدولة (scheduled jobs) وحصص tighter | تقليل فرص التنفيذ الدوري | تجميع العمل داخل نوافذ الصيانة، تسامح مع التأجيل، وعدم الاعتماد على دقّة المؤقّتات — طابور outbox هو مصدر الحقيقة |

### أوضاع المشاركة (user-controlled)

| الوضع | سلوك الشبكة | احترام القيود |
|-------|-------------|----------------|
| `ACTIVE` | الواجهة مرئية: استماع NSD، اتصالات صادرة/واردة، تفريغ الطابور فورًا | خدمة أمامية مُعلنة نوعها، إشعار مرئي للمستخدم |
| `BACKGROUND` | استمرارية الجلسات مع إشعار أمامي دائم، معدل أقل | خدمة أمامية مستمرة مع consent ضمني (ظهور الإشعار) |
| `BATTERY_SAVER` | لا خدمة دائمة؛ محاولات محدّدة عبر آلية مجدولة | عمل داخل حصص النظام، تسامح مع التأجيل |
| `OFFLINE` | لا شبكة إطلاقًا؛ الطابور محلي | لا خدمة، لا مهام، صفر نشاط شبكي |