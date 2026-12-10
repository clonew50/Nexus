# tests — اختبارات الأجهزة والشبكة

هذا المجلد مخصّص لاختبارات **الجهاز والشبكة الحقيقية** لـ Nexus، منفصلة عن اختبارات الوحدة في `:core` (`./gradlew :core:jvmTest`). v0.1 يقدم الوحدتين؛ هذا المجلد يحتوي حاليًا هذا الملف التمهيدي فقط، وسكربتاته مخطّطة بحسب ROADMAP.md (المرحلة 11: testing — PARTIAL).

## ما سيحتويه

```
tests/
├── README.md              # هذا الملف
├── scripts/               # سكربتات bash تعمل على جهازين عبر adb
│   ├── env.sh             # إعداد: A/B serials، بناء app، تثبيت
│   ├── same-wifi.sh       # مصفوفة الحالة 1
│   ├── two-wifi.sh        # الحالة 2
│   ├── wifi-vs-cellular.sh# الحالة 3
│   ├── ip-change.sh       # الحالة 4
│   ├── internet-drop.sh   # الحالة 5
│   ├── reboot.sh          # الحالة 6
│   ├── reinstall.sh       # الحالة 7
│   ├── identity-loss.sh   # الحالة 8
│   ├── many-peers.sh      # الحالة 9
│   └── malicious-peer.sh  # الحالة 10 (سكربت "نظير خبيث" يرفض توقيعًا/يعيد رسالة)
├── playbook/              # playbook شروط الشبكة: أوامر adb و profile لكل حالة
│   ├── network-conditions.md
│   └── results/           # مخرجات التشغيل (logs، لقطات، جدول نجاح/فشل)
└── matrix.md              # جدول المصفوفة الكامل والحالات المتقاطعة
```

## مصفوفة الحالات (كما في docs/TESTING.md)

`same-wifi` · `two-wifi` · `wifi-vs-cellular` · `ip-change` · `internet-drop` · `reboot` · `reinstall` · `identity-loss` · `many-peers` · `malicious-peers` (و `dht-node-churn` = post-MVP، يُعطَّل في v0.1).

## كيف سيُشغَّل (بعد إضافة السكربتات)

```bash
# بناء ثم تثبيت على جهازين (A و B)
cd android && ./gradlew :app:assembleDebug && cd ..
adb -s A install -r android/app/build/outputs/apk/debug/app-debug.apk
adb -s B install -r android/app/build/outputs/apk/debug/app-debug.apk
tests/scripts/env.sh --a A --b B
tests/scripts/same-wifi.sh
```

## قواعد

- السجلات تُجمع عبر `adb logcat` بلا أي بيانات هوية (لا بذور، لا مفاتيح).
- فشل الاتصال تحت CGNAT فشل متوقّع ومقبول (موثّق كقيد: no relay by design).