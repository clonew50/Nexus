# Nexus

تطبيق مراسلة ندّي (Peer-to-Peer) لنظام **Android فقط**. لا خوادم مركزية ولا شركات استضافة ولا خدمات سحابية (Firebase/Supabase) ولا وسائط خارجية (STUN/TURN) ولا قواعد بيانات سحابية: **أجهزة المستخدمين هي بنية الشبكة التحتية**. كل جهاز يولّد هويته، يخزّن رسائله، يشفّرها، ويتصل بأجهزة النظراء مباشرة عبر TCP. عندما يكون الطرف غير متصل، تبقى الرسائل في طابور محلي على جهاز المُرسل وتُعاد المحاولة حتى الاتصال — ولا تُحفَظ لدى أي طرف ثالث.

## الحالة الحالية

الإصدار `0.1.0-mvp` (versionCode 1). المنفَّذ في هذا المستودع:

- **الهوية**: بذرة Ed25519 بحجم 32 بايت ملتفّة بمفتاح Android Keystore عبر AES-GCM، ومفتاح X25519 طويل الأمد لكل هوية. PeerID = `nexus:peer:` + 50 حرفًا base36 من SHA-256(ed25519Pub || x25519Pub).
- **الاكتشاف والاتصال**: NSD عبر الخدمة `_nexus._tcp.` على الشبكة المحلية، اتصال TCP مباشر، و Bootstrap عبر رمز QR (`nexus://i/<base64url>`) أو إدخال يدوي لنقطة طرفية.
- **التشفير**: جلسة نقل مستوحاة من Noise-XX (مفاتيح لكل جلسة عبر HKDF-SHA256 فوق DHs من نوع ee/es/se مع salt للنسخة الحوارية) **و** تشفير طرف-لطرف على مستوى التطبيق لكل محادثة (X25519 static-static كمفتاح جذري، سلسلة مفاتيح HKDF سرّية-للامام لكل رسالة، عدّادات لكل اتجاه، وتدوير ratchet عند كل epoch جلسة). كل رسالة تحمل توقيع Ed25519.
- **المراسلة**: إرسال واستقبال نصوص مع ACK وطابور store-and-forward بإعادة محاولة بـ exponential backoff.
- **التخزين المحلي**: قاعدة بيانات Room على الجهاز فقط.
- **الواجهة**: Jetpack Compose (BOM 2024.10.01) مع شاشة إحصاءات الشبكة.
- **أوضاع المشاركة في الشبكة**: ACTIVE / BACKGROUND / BATTERY_SAVER / OFFLINE.

## المتطلبات والبناء والتشغيل

المتطلبات: JDK 17 و Android SDK في `/opt/android-sdk` (التفاصيل في [docs/BUILD.md](docs/BUILD.md)).

```bash
cd android
./gradlew :core:jvmTest          # اختبارات الوحدة في :core (JUnit4)
./gradlew :app:assembleDebug     # بناء APK للتصحيح
./gradlew :app:installDebug      # التثبيت على جهاز موصول
```

إن كان ملف `gradle/wrapper/gradle-wrapper.jar` مفقودًا (نسخة أولى للمستودع):

```bash
cd android && gradle wrapper --gradle-version 8.9
```

## هيكل المشروع

```
Nexus/
├── android/
│   ├── core/          # Kotlin/JVM خالص: crypto, identity, protocol, outbox (اختبارات JUnit4)
│   ├── app/           # تطبيق Android: Keystore, Room, TCP transport, NSD, Compose UI, foreground service
│   ├── gradle/        # إعدادات Gradle و version catalog
│   └── settings.gradle.kts
├── docs/              # هذا التوثيق: ARCHITECTURE, SECURITY, PRIVACY, VISION, TESTING, BUILD
├── protocol/          # مواصفة البروتوكول
└── tests/             # سكربتات اختبار الأجهزة والشبكة (مخطّطة)
```

## الرخصة

MIT — انظر [LICENSE](LICENSE).

## الوثائق

[ROADMAP.md](ROADMAP.md) · [CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md) · [docs/VISION.md](docs/VISION.md) · [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) · [docs/SECURITY.md](docs/SECURITY.md) · [docs/PRIVACY.md](docs/PRIVACY.md) · [docs/TESTING.md](docs/TESTING.md) · [docs/BUILD.md](docs/BUILD.md) · [tests/README.md](tests/README.md)

## English summary

Nexus is a decentralized, serverless peer-to-peer messaging app for Android only. There are no central servers, hosting providers, cloud databases, or external STUN/TURN relays: the users' devices themselves are the network. Each device holds an Ed25519/X25519 identity (PeerID = `nexus:peer:<base36>`), discovers peers via Android NSD (`_nexus._tcp.`) on the local network, bootstraps via invite QR codes (`nexus://i/<base64url>`), and connects over direct TCP. Messaging is protected by a Noise-XX-inspired transport session plus per-conversation end-to-end encryption (X25519 root, HKDF-SHA256 forward-secret chains, per-direction counters), with every application message Ed25519-signed. Messages destined to offline peers are queued on the sender's device and retried with exponential backoff — never stored on third parties. State lives in a local Room database; the UI is Jetpack Compose. This repo implements the 0.1.0-mvp: identity, crypto, direct TCP + NSD + QR bootstrap, E2E encrypted text messaging with ACK + queue, local persistence, and a network stats screen. Groups, file transfer, calls, and the Kademlia DHT are explicitly post-MVP.