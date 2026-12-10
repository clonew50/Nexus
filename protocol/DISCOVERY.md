# NEXUS DISCOVERY — الاكتشاف والمساعدة الأولى (Normative)

> الحالة: معيارية (الأقسام 1–4) + مخطّطة (القسم 5، post-MVP). الإصدار: `0x01` / `nexus-protocol/1`.
> لا خوادم، بلا STUN/TURN في v1. الاكتشاف يعمل عبر ثلاث قنوات فقط: **الشبكة المحلية (NSD)**، **الدعوة (QR/نص)**، **الإدخال اليدوي**.

---

## 1. نظرة عامة

```
┌──────────────────────────────────────────────────────────────┐
│  القناة 1: NSD (_nexus._tcp.)                                │
│     نفس الشبكة المحلية فقط                                   │
├──────────────────────────────────────────────────────────────┤
│  القناة 2: Invite (nexus://i/<base64url>)                    │
│     QR أو نص منسوخ — قناة خارج النطاق (OOB)                  │
├──────────────────────────────────────────────────────────────┤
│  القناة 3: Manual entry (PeerID + host:port)                 │
│     يقرأه المستخدم من مصدر يثق به                            │
└──────────────────────────────────────────────────────────────┘
                        │
                        ▼
              TCP → Handshake → AUTH
              (الهوية تُثبَّت هنا دائمًا، لا في طبقة الاكتشاف)
```

**قاعدة حاكمة**: الاكتشاف **لا يُثبت الهوية**. الطبقتان 1–3 تُنتج مرشّحين (candidates) فقط؛ المصافحة والـ AUTH record هما ما يُثبِّت الهوية فعليًا. أي عدم تطابق ⇒ `CLOSE(0x0001)`.

---

## 2. NSD — الشبكة المحلية (Network Service Discovery)

### 2.1 إعلان الخدمة (كل جهاز)

| البند | القيمة |
|---|---|
| نوع الخدمة | `_nexus._tcp.` (Android `NsdServiceInfo`, protocol `TCP`) |
| اسم المثيل (`service name`) | **PeerID الكامل** — `nexus:peer:<50 chars>` (61 حرفًا) |
| TXT `pid` | نفس الـ PeerID |
| TXT `fp` | بصمة Ed25519 = أول 8 hex من `SHA-256(edPub)` (مثال `b3ff05ad`) |
| TXT `v` | `"1"` (إصدار الاكتشاف) |

### 2.2 التدفق الكامل

```
[Responder]                     [Initiator]
registerService()               
   _nexus._tcp.                 discoverServices(_nexus._tcp.)
   name = PeerID                     │
   txt = pid,fp,v=1                  ▼
   port = <listen>              onServiceFound(service)
                                     │  service.name == PeerID
                                     ▼
                              resolveService(service)
                                     │  → host, port
                                     ▼
                              TCP connect(host, port)
                                     ▼
                              HELLO ──▶  WELCOME ◀──
                                     ▼
                              DATA seq=0 AUTH (kAB)
                                     │
                    ┌────────────────┴────────────────┐
                    ▼                                 ▼
        edPub من HELLO/WELCOME               التحقق من AUTH:
        X25519 static + PeerID               (أ) sig(Ed25519) على
                    │                        SHA-256(TH)‖peerId
                    ▼                        (ب) PeerID المعلن يطابق
        PeerID مُشتقّ = PeerID المعلن؟        مفاتيح HELLO/WELCOME
                    │                        (ج) clock skew ≤ 15min
            ┌───────┴────────┐
            ▼                ▼
          ✅ نعم           ❌ لا → CLOSE(0x0001)
```

### 2.3 قواعد NSD (MUST)

1. **MUST**: التحقق من مطابقة `PeerID` المعلن للمفاتيح المستخرجة من المصافحة قبل قبول الجلسة.
2. **MUST**: تجاهل أي خدمة بنوع غير `_nexus._tcp.` أو TXT غائب.
3. **MUST NOT**: اعتبار NSD وحده مصدرًا للهوية ( spoofable محليًا: أي جهاز يعلن اسم عقدة آخر).
4. **SHOULD**: إعلاء أولوية للأجهزة ذات `fp` مطابقة لجهاز معروف (trusted fingerprint pinning).
5. **SHOULD**: التعامل مع انقطاع NSD (`onServiceLost`) بإلغاء أي محاولة اتصال معلّقة لذلك الاسم.
6. **MAY**: الجمع بين نتائج NSD ونتائج الإدخال اليدوي في قائمة مرشّحين واحدة.

### 2.4 أخطاء شائعة

| العَرَض | السبب | المعالجة |
|---|---|---|
| `onServiceLost` أثناء resolve | النظير أُغلق | إعادة الاكتشاف |
| `resolve` يفشل بـ `FAILURE_ALREADY_ACTIVE` | resolve مزدوج | إلغاء/إعادة |
| `register` يفشل بـ `FAILURE_ALREADY_ACTIVE` | تسجيل مكرر | إلغاء التسجيل أولًا |
| `fp` غير مطابق بعد المصافحة | انتحال NSD | `CLOSE(0x0001)` + تجاهل الخدمة |

---

## 3. الدعوة (Invite) — تجربة Bootstrap

### 3.1 البنية

URI: `nexus://i/` + base64url للـ blob (تفصيل IDENTITY.md §6):

```
blob = u8 version=1 || edPub(32) || xPub(32)
     || varbytes peerId || varbytes username || u64 timestampMs || sig(64)
sig  = Ed25519.sign(edSeed, version || edPub || xPub || peerId || username || timestampMs)
```

### 3.2 التحقق عند الاستلام (MUST، شرطان)

1. `Ed25519.verify(edPub, canonical, sig)`.
2. `PeerID.derive(edPub, xPub) == peerId` — يمنع خلط مففتاحين.

### 3.3 تجربة المستخدم (UX Flow)

```
1) A يفتح "دعوة" → يعرض QR + نص قابل للنسخ
   ┌─────────────────────────────┐
   │  nexus://i/AYI5DXv8hsfS…    │
   │        [QR bitmap]          │
   └─────────────────────────────┘
2) B يمسح QR (أو يلصق النص)
   → decode → verify → عرض بطاقة "peerId + username + بصمة + تاريخ"
3) B يؤكّد → يُخزَّن مرشّح (candidate) في DB محلي
4) عند أوّل اتصال: TCP (endpoint محلي من NSD، أو يُدخله B يدويًا)
   → Handshake → AUTH → مطابقة → محادثة
```

### 3.4 ما لا تفعله الدعوة

| الادعاء | الواقع |
|---|---|
| الدعوة تُنشئ جلسة | ❌ هي نقطة انطلاق لمرشّح فقط |
| الدعوة تمنح وصولاً دائمًا | ❌ يبقى PIN/signature قائمًا؛ لا replay عبر جلسات (ث مختلفة) |
| الدعوة تحمل endpoint اتصال في v1 | ❌ الوسم `0x03` محجوز لفارغ في v1.0 |

### 3.5 قابلية التوسّع

* **MAY**: قائمة `transports` اختيارية. الوسم `0x03` محجوز لنقاط TCP (`host/port`) — **فارغ في v1.0**.
* مستقبلًا: `0x03` يسمح بدعوة تحمل endpoint واحد أو أكثر (LAN + WAN).

---

## 4. الإدخال اليدوي (Manual Entry)

الواجهة تعرض `PeerID` + حقلين `host` و `port` (أو `host:port`).

**MUST**: التحقق الشكلي قبل الاتصال:

```kotlin
PeerId.requireValid(input)      // "nexus:peer:" + 50 base36
port ∈ 1..65535
```

**MUST**: لا يُقبل اتصال إذا لم تُستوفَ الصياغة؛ **MUST**: الهوية تُثبَّت لاحقًا عبر AUTH لا عبر الإدخال.

**SHOULD**: حفظ النقاط الطرفية الناجحة فقط. **SHOULD NOT**: حفظ كل ما يُدخله المستخدم (pinning للفشل يضخّم سطح الهجوم).

---

## 5. خطة DHT (Phase 2 — Post-MVP)

> **غير مُنفَّذ في v1**. مخطّط فقط لتوضيح المسار. لا يُرسل أي حزمة DHT في v1.0.

### 5.1 لماذا تأجّل DHT عن v0.1

1. **الاكتشاف LAN يكفي للحالة MVP**: الاستخدام الأول داخل شبكة محلية واحدة.
2. **الإدخال اليدوي + QR** يغطيان الحالات البعيدة بلا بنية تحتية.
3. **DHT يضيف سطح هجوم**: eclipse، Sybil، تقسيم (partitioning)، تسميم سجلات.
4. **التكلفة التشغيلية**: maintenance، rejoin، churn — عبء على تطبيق هاتف.

### 5.2 التصميم المخطّط (Kademlia)

**مسافات ومعرّفات**

```
nodeId = first20bytes( SHA-256(edPub || xPub) )     # 160-bit، مركّب من PeerID نفسه
distance(a, b) = a XOR b
```

**جدول التوجيه (Routing Table)**

| البند | القيمة |
|---|---|
| `k` (حجم الدلو) | **20** |
| `α` / alpha (التزامن) | **3** |
| `bits` | 160 |
| تقسيم | k-buckets، دلو `i` = `[2^i, 2^(i+1))` |

قواعد: دلو واحد لكل مسافة؛ استبدال LRU عند الامتلاء (`PING` للتحقق من الحياة)؛ دلو واحد لا يتضمّن نفسك.

**سجلات النظير (Peer Record)**

```text
peerRecord = nodeId(20) || edPub(32) || xPub(32)
          || varbytes peerId || varbytes endpoints[]      # host:port
          || u64 seq || i64 timestampMs || sig(64)
sig = Ed25519.sign(edSeed, all fields above except sig)
```

**TTL وإعادة النشر**

| البند | القيمة المخطّطة |
|---|---|
| TTL السجل | 24 ساعة |
| إعادة النشر | كل 6 ساعات |
| تحديث الدلو | كل 1 ساعة (`FIND_NODE` على مُعرّف عشوائي في المدى) |

### 5.3 دفاعات مضادة للتسميم (Anti-Poisoning)

1. **MUST**: التحقق من توقيع Ed25519 على كل سجل قبل قبوله.
2. **MUST**: رفض أي `seq` أقل من المسجَّل لنفس `nodeId` (last-write-wins بـ `seq`).
3. **MUST**: إعادة التحقق من الـ `endpoints` عبر اتصال + مصافحة + AUTH قبل تثبيتها في الجدول.
4. **MUST**: رفض `nodeId` مخادع لا يطابق `SHA-256(edPub ‖ xPub)`.
5. **SHOULD**: تحديد معدّل الاستعلامات لكل نظير، وعقوبات على الردود الفاسدة.
6. **SHOULD**: تضميد `k` نظائر مستقلّة (path diversity) لمواجهة eclipse.

### 5.4 Bootstrap عبر رسم الدعوات (Trust Anchors)

```
حيث لا توجد سلطة إصدار شهادات، الرسم الاجتماعي **هو** المرجع:
  node ──invite──▶ peer  (تم التحقق منه OOB: QR/نص + SafetyNumber)
```
* كل عقدة تُ初始化 جدولها من **الدعوات المُتحقَّقة فقط**.
* كل record يُوسّع من نظير موثوق؛ لا يُقبل record لا يمكن تتبّعه إلى مرساة دعوة.
* هذا يحوّل «الثقة في الغرباء» إلى «الثقة في من قَبِلتَه فعلًا».

---

## 6. ملخّص قواعد الاكتشاف

| القناة | النطاق | تُثبت الهوية؟ | endpoint في v1 |
|---|---|---|---|
| NSD `_nexus._tcp.` | LAN | ❌ (المصافحة تفعل) | host/port من resolve |
| Invite `nexus://i/` | OOB / أي | ❌ (التوقيع يثبت ملكية المفاتيح لحظة الإنشاء فقط) | ❌ (`0x03` فارغ) |
| Manual entry | OOB / أي | ❌ | ✅ `host:port` |
| DHT | عالمي | ❌ | post-MVP |