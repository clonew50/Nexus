# BUILD — بناء المشروع

Nexus مشروع Android واحد (`android/`) بوحدتين: `:core` (Kotlin/JVM خالص) و `:app` (تطبيق Android).

## 1. المتطلبات

| المتطلب | النسخة/القيمة | ملاحظات |
|---------|---------------|---------|
| JDK | 17 | `java -version` يجب أن تُظهر 17 |
| Gradle | 8.9 (عبر wrapper) | إن كان الـ wrapper مفقودًا: `gradle wrapper --gradle-version 8.9` |
| Kotlin | 2.0.21 | مُدار عبر version catalog |
| AGP | 8.7.3 | |
| Android SDK | مسار `/opt/android-sdk` | `compileSdk 36`, `targetSdk 35`, `minSdk 26` |

إعداد مسار Android SDK (إحدى الطريقتين):

1. ملف `android/local.properties` المحلي (غير مُتتبَّع في git):

```
sdk.dir=/opt/android-sdk
```

2. أو متغيّر بيئة:

```bash
export ANDROID_HOME=/opt/android-sdk
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
```

## 2. الأوامر

كل الأوامر من مجلد `android/`:

```bash
cd android
./gradlew :core:test          # اختبارات الوحدة في :core (JUnit4، Kotlin JVM)
./gradlew :app:assembleDebug  # بناء APK للتصحيح
./gradlew :app:installDebug   # التثبيت على جهاز/محاكي موصول
./gradlew clean               # تنظيف
./gradlew build               # بناء كامل + اختبارات
```

مخرجات البناء:
- APK التصحيح: `android/app/build/outputs/apk/debug/app-debug.apk`.
- تقارير الاختبار: `android/core/build/reports/tests/` و `android/core/build/test-results/`.

## 3. الـ wrapper في نسخة أولى

إن كان `android/gradle/wrapper/gradle-wrapper.jar` غير موجود في المستودع (نسخة أولى بلا ثنائيات):

```bash
cd android
gradle wrapper --gradle-version 8.9
./gradlew :app:assembleDebug
```

## 4. التوقيع للإصدار (Release signing)

لا تُحفظ مفاتيح التوقيع في المستودع نهائيًا. الطريقة المعتمدة:

1. أنشئ keystore الخاص بك:

```bash
keytool -genkeypair -v -keystore nexus-release.jks -keyalg RSA -keysize 4096 \
  -validity 10000 -alias nexus
```

2. مرّر بيانات التوقيع عبر متغيّرات بيئة أو ملف `keystore.properties` **خارج** git (تُضاف إلى `.gitignore`):

```
NEXUS_STORE_FILE=/path/to/nexus-release.jks
NEXUS_STORE_PASSWORD=...
NEXUS_KEY_ALIAS=nexus
NEXUS_KEY_PASSWORD=...
```

3. بناء إصدار موقّع:

```bash
cd android
./gradlew :app:assembleRelease
```

- مفاتيح الإصدار خاصة بالمشرفين؛ فقدانها يعني عدم القدرة على تحديث نفس التطبيق لاحقًا.
- للنشر على F-Droid/ sideload: APK موقّع بمفتاحك أو بإعداد المطوّر المعلن؛ لا خدمات توزيع سحابية.

## 5. ملاحظات مشاكل شائعة

| المشكلة | الحل |
|---------|------|
| `SDK location not found` | عرّف `sdk.dir` في `local.properties` أو `ANDROID_HOME` |
| `Unsupported class file major version` | استخدم JDK 17 لا أحدث |
| فشل تحميل اعتماديات Google/AndroidX | تأكد من وصول الشبكة إلى `google()`/`mavenCentral()` أثناء البناء فقط — لا علاقة لها بتشغيل التطبيق |
| `compileSdk` غير متوفر | ثبّت platform 36 و build-tools من `sdkmanager` |
## 6. البناء على معمارية ARM64 (خادم / Apple Silicon)

أدوات `build-tools` من Android SDK منشورة لـ x86_64 فقط، فلا تعمل على معالج arm64. الحل المُجَرَّب في هذا المستودع هو تشغيلها عبر `qemu-x86_64` مع sysroot لـ glibc:

```bash
sudo apt-get install -y qemu-user-static binfmt-support libc6-amd64-cross libstdc++6-amd64-cross

# غلاف ثابت يحوّل نداء aapt2 إلى تشغيله داخل qemu
sudo tee /usr/local/bin/aapt2 >/dev/null <<'WRAP'
#!/bin/sh
exec /usr/bin/qemu-x86_64-static -L /usr/x86_64-linux-gnu \
  /opt/android-sdk/build-tools/36.0.0/aapt2.real "$@"
WRAP
sudo chmod +x /usr/local/bin/aapt2
/opt/android-sdk/build-tools/36.0.0/aapt2 version   # يجب أن تطبع الإصدار
```

ثم في `gradle.properties` (مُعد مسبقًا في هذا المستودع):

```properties
android.aapt2FromMavenOverride=/usr/local/bin/aapt2
```

أي أن AGP يتجاوز نسخة aapt2 التي يحمّلها من Maven ويستخدم الغلاف المحلي. البناء الكامل:

```bash
GRADLE_USER_HOME=/tmp/opencode/gradlehome /tmp/opencode/gradle-8.9/bin/gradle \
  -p /root/workspace/Nexus :app:assembleDebug
# المخرج: app/build/outputs/apk/debug/app-debug.apk
```

ملاحظات:
- لا تلُفّ ملفات aapt2 داخل `~/.gradle/caches/.../transforms/` — Gradle يعيد استخراجها من الملف الأرشيفي فتتُفقد اللفّة. الـ override هو الحل الدائم.
- على جهاز x86_64 عادي: احذف/علّق سطر `android.aapt2FromMavenOverride`؛ الأدوات الأصلية تعمل مباشرة.
- الحجم الحالي للـ APK ~22MB معظمه ملفات لغات BouncyCastle؛ يمكن تصغيره لاحقًا باستثناء `org/bouncycastle/**/*.properties` من `packagingOptions`.
