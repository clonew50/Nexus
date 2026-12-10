# NEXUS PROTOCOL v1 — المواصفة الرئيسية (Master Specification)

> **الحالة**: معيارية (Normative). **معرّف الإصدار السلكي**: `0x01`. **سلسلة إصدار التطبيق**: `nexus-protocol/1`.
> **اللغة**: العربية للمنطوق، والإنجليزية لكل أسماء الحقول والثوابت والكتل البرمجية.
> **النطاق**: هذه الوثيقة وحدها كافية لفهم البروتوكول كاملًا وتنفيذه بتوافق تام مع `android/core`.
> **قاعدة السلطة**: في حال تعارض هذه الوثيقة مع الشيفرة، الشيفرة في `android/core` هي المرجع النهائي للسلوك (وتفاصيل المطابقة في §11 من هذه الوثيقة وفي CONNECTION.md).

---

## 1. نظرة عامة (Overview)

Nexus بروتوكول مراسلة **ندّي لندّي (serverless P2P)**. لا يوجد خادم، ولا مستودع سحابي، ولا relays خارجية؛ كل جهاز هو في الوقت نفسه عميل وخادم. يعتمد البروتوكول على:

1. **TCP** كوسيط نقل وحيد (إطارات محدودة الطول مسبوقة بـ magic).
2. **مصافحة** مستوحاة من Noise XX فوق HELLO/WELCOME نصّية صريحة (non-encrypted) تحمل توقيعات Ed25519.
3. **جلسة نقل** بمفاتيح مشتقّة عبر HKDF-SHA256، وسجلات AEAD من ChaCha20Poly1305.
4. **تشفير طرف-لطرف (E2E)** لكل محادثة: مفتاح جذري X25519 ثابت-ثابت + سلسلة HKDF أحادية الاتجاه لكل اتجاه.
5. **طابور على جهاز المُرسل (store-and-forward)** للرسائل الموجهة لأقران غير متصلين، بإعادة محاولة أُسّية.
6. **هوية** Ed25519 + X25519 طويلة الأمد، و PeerID مشتق منها تحليليًا.

### مبدأ التصميم المركزي

> لا تُشفَّر ولا تُوقَّع إلا ما تستطيع التحقق منه. الطبقات الدنيا توفر السرية والنزاهة للقناة، والطبقة العليا توفر السرية والنزاهة والمصادقة للمحتوى، والهوية تربط الاثنين بـ PeerID.

---

## 2. اصطلاحات (Conventions)

| الاصطلاح | القاعدة |
|---|---|
| ترتيب البايتات | **Big-endian** لكل الأعداد الصحيحة (`u8`, `u16`, `u32`, `u64`, `i64`) |
| `varbytes` | طول `varint` (LEB128 غير موقّع) ثم البايتات الخام. `0xFFFFFFFF` (4 بايتات حماية) يعني "غائب/absent" |
| `varint` | LEB128، حد أقصى 10 بايتات، `shift <= 63` وإلا رفض |
| Hex | أحرف صغيرة، بلا فواصل |
| التوقيع | Ed25519 فوق بايتات canonical محددة لكل رسالة (انظر §7) |
| AEAD | ChaCha20Poly1305، مفتاح 32، nonce 12، tag 16، دائمًا `ciphertext||tag` |
| i64 | signed big-endian، عدد كليّ بالمللي ثانية منذ Unix epoch (`System.currentTimeMillis()`) |
| وقت الجلسة | يُقبل انحراف ساعة ≤ ±15 دقيقة؛ يُرفض ما يتجاوز ذلك (انظر CONNECTION.md) |

كلمات المطابقة (RFC 2119): **MUST / MUST NOT / SHOULD / MAY**.

---

## 3. الطبقات (Layer Stack)

```
┌──────────────────────────────────────────────────────────────┐
│  5 │ E2E Application Envelope   (MESSAGING.md)              │  envelope + Ed25519 sig
├──────────────────────────────────────────────────────────────┤
│  4 │ Conversation Key Schedule  (MESSAGING.md)               │  rootK, ES, sk_i chain
├──────────────────────────────────────────────────────────────┤
│  3 │ Session Records (AEAD)     (CONNECTION.md)              │  AUTH / MSG / ACK / CLOSE
├──────────────────────────────────────────────────────────────┤
│  2 │ Session Keys + Handshake   (CONNECTION.md)              │  TH → M → kAB / kBA
├──────────────────────────────────────────────────────────────┤
│  1 │ Frame Layer                (CONNECTION.md)              │  6-byte header + payload
├──────────────────────────────────────────────────────────────┤
│  0 │ TCP                        (CONNECTION.md)              │  length-prefixed streams
└──────────────────────────────────────────────────────────────┘
```

تسلسل التحقيق: `HELLO` → `WELCOME` → مفاتيح الجلسة → `AUTH` (kAB/kBA) → `MSG` (مفاتيح المحادثة) → `ACK`.

---

## 4. طبقة الإطار (Frame Layer)

### 4.1 رأس الإطار — 6 بايتات (Wire.Frame.encode)

| الإزاحة | الحقل | الحجم | القيمة / القاعدة |
|---|---|---|---|
| 0 | `magic[0]` | 1 | `0x4E` = `'N'` |
| 1 | `magic[1]` | 1 | `0x58` = `'X'` |
| 2 | `version` | 1 | `0x01` (= `Wire.VERSION`) |
| 3 | `type` | 1 | `FrameType.id` (انظر §4.2) |
| 4 | `payloadLength` | 4 | `u32` BE، **≤ `0x1000000`** (16 MiB = 16,777,216) |

**الحد الأقصى للحمل**: `Wire.MAX_PAYLOAD = 16 shl 20 = 0x1000000 = 16777216` بايت. أي `payloadLength` أكبر → رفض.

### 4.2 أنواع الإطارات (FrameType)

| الاسم | القيمة | الاتجاه | يشكّل AEAD؟ | الاستعلام قبل المصادقة؟ |
|---|---|---|---|---|
| `HELLO` | `0x10` | initiator → responder | لا | نعم (بادئة المصافحة) |
| `WELCOME` | `0x11` | responder → initiator | لا | نعم |
| `PING` | `0x12` | أيّ اتجاه | لا | **نعم فقط** |
| `PONG` | `0x13` | أيّ اتجاه | لا | **نعم فقط** |
| `DATA` | `0x20` | أيّ اتجاه | **نعم** | لا (بعد المصافحة فقط) |
| `CLOSE` | `0x2F` | أيّ اتجاه | لا | نعم |

`PING`/`PONG` حمولتهما **صفر** بايتات دائمًا (`Frame.ping()` / `Frame.pong()`).
`CLOSE` حمولته **نص UTF-8** للسبب (Free-form string)، غير مشفّر.

### 4.3 قواعد الرفض (Rejection)

عند فك ترميز الرأس، يُرفض الإطار (`ProtocolException`) إذا:

1. `bytes.size < 6` → `header too short`.
2. `magic != 0x4E 0x58` → `bad magic`.
3. `version != 0x01` → `unsupported protocol version <v>`.
4. `type` غير معروف → `unknown frame type 0x<hex>`.
5. `payloadLength > 0x1000000` → رفض قبل التخصيص.

**أخطاء البروتوكول المتكرّرة**: تُغلق الاتصال فورًا، مع backoff أُسّي قبل إعادة المحاولة (§8.4، CONNECTION.md).

### 4.4 قاعدة التوافق

أنواع الإطارات غير المعروفة **تُهمَل** (تُتخطى بايتات `payloadLength`) ولا تُعدّ قاتلة *طالما* الرأس سليم. عدم توافق `version` الأكبر → `CLOSE` مع سبب (`CONNECTION.md`).

---

## 5. المصافحة (Handshake)

### 5.1 HELLO — 137 بايت (initiator → responder)

| الإزاحة | الحقل | الحجم | القاعدة |
|---|---|---|---|
| 0 | `version` | 1 | `0x01` |
| 1 | `ephemeralX25519Public` | 32 | مفتاح مؤقت، جديد لكل جلسة |
| 33 | `staticX25519Public` | 32 | مفتاح X25519 طويل الأمد للمُعرِّف |
| 65 | `timestampMs` | 8 | `i64` BE |
| 73 | `signature` | 64 | Ed25519 |

**بايتات توقيع HELLO** (74 بايت):
```
0x10 || version(1) || ephemeralX25519Public(32) || staticX25519Public(32) || timestampMs(8)
```

### 5.2 WELCOME — 169 بايت (responder → initiator)

| الإزاحة | الحقل | الحجم | القاعدة |
|---|---|---|---|
| 0 | `version` | 1 | `0x01` |
| 1 | `serverEphemeralX25519Public` | 32 | |
| 33 | `serverStaticX25519Public` | 32 | |
| 65 | `timestampMs` | 8 | `i64` BE |
| 73 | `clientEphemeralX25519Public` | 32 | **صدى** لمفتاح العميل المؤقت |
| 105 | `signature` | 64 | Ed25519 |

**بايتات توقيع WELCOME** (107 بايت):
```
0x11 || version(1) || serverEphemeralX25519Public(32) || serverStaticX25519Public(32)
     || clientEphemeralX25519Public(32) || timestampMs(8)
```

### 5.3 التحقق من أطراف المصافحة

* العميل يتحقق من توقيع WELCOME بـ `serverEd25519PublicKey` (المعرّف المتوقّع للخادم).
* الخادم يتحقق من توقيع HELLO بـ `clientEd25519PublicKey`.
* **MUST**: الصدى `clientEphemeralX25519Public` = المفتاح المؤقت الذي أرسله العميل؛ وإلا رفض.
* **MUST**: عدم تطابق `version` أو بايتات زائدة (`trailing bytes`) → `HandshakeError`.
* **MUST**: انحراف الوقت > 15 دقيقة → رفض.

### 5.4 تجزئة النص (Transcript Hash)

```
TH = SHA-256( VERSION(1) || "nexus-handshake-v1"(18) || 0x00(1) || HELLO(137) || WELCOME(169) )
```
`Handshake.DOMAIN = "nexus-handshake-v1"`. البايت `0x00` **فاصل صريح** موجود في الشيفرة.
مصطلح الدالة: `Handshake.transcript(helloRaw, welcomeRaw)` حيث `raw` = الحِمل الكامل **كما أُرسل**.

### 5.5 السر الرئيسي (Master Secret)

```
M = HKDF-SHA256( IKM = X25519(ee) || X25519(es) || X25519(se),
                 salt = TH, info = "nexus session v1", L = 32 )
```
حيث: `ee = X25519(initiatorEphemeralPriv, responderEphemeralPub)`،
`es = X25519(initiatorEphemeralPriv, responderStaticPub)`،
`se = X25519(initiatorStaticPriv, responderEphemeralPub)`.
`IKM` = 96 بايت (32+32+32).

### 5.6 مفاتيح النقل (Transport Keys)

```
(kAB, kBA) = HKDF-SHA256( IKM = M, salt = TH, info = "nexus session v1 transport", L = 64 )
kAB = أول 32 بايت،  kBA = آخر 32 بايت
```
* المُبادِر (العميل، الطرف "A"): **يُرسل** بـ `kAB`، **يستقبل** بـ `kBA`.
* المجيب (الخادم، الطرف "B"): **يُرسل** بـ `kBA`، **يستقبل** بـ `kAB`.

> ⚠️ **مطابقة الشيفرة**: `Handshake.deriveTransportKeys` في `Noise.kt` الشحنة الحالية دالة WIP
> غير مُستدعاة ولا تُنتج `M` كما هنا؛ **هذا القسم هو المرجع المعياري**، ويجب على المنفّذين
> اشتقاق `M` من `ee||es||se` ثم `kAB/kBA` منه. المثال العددي في §9 يُحقّق تطابق `M` من الجانبين.

---

## 6. سجلات الجلسة (Session Records)

كل سجل هو **حِمل إطار `DATA` (`0x20`)**، مؤمّن بـ ChaCha20Poly1305:

```
payload(DATA) = seq(4, u32 BE) || ChaCha20Poly1305_ciphertext || tag(16)
```

| الحقل | الحجم | القاعدة |
|---|---|---|
| `seq` | 4 | `u32` BE، يبدأ من `0`، **تزايد صارم** لكل اتجاه |
| ciphertext | `len-4-16` | ChaCha20Poly1305 |
| tag | 16 | Poly1305 |

**Nonce** (12 بايت): `seq(4 BE) || 0x00 × 8`
**AAD** (11 بايت): `frameHeader(6) || seq(4) || directionByte(1)`
`directionByte`: `0x00` = client→server، `0x01` = server→client.

**قواعد `seq`** (MUST):
* يبدأ من `0` لكل اتجاه لكل جلسة.
* تزايد **بمقدار 1** بالضبط. لا فراغات، لا تكرار.
* أي `seq` معاد أو متراجع أو منقوص → **`REPLAY_DETECTED` وقطع فوري**.

### 6.1 أنواع السجلات (recordType)

| الاسم | القيمة | البناء | الحالة |
|---|---|---|---|
| `AUTH` | `0x01` | `u8 recordType \|\| varbytes peerId \|\| sig(64) \|\| i64 timestampMs` | أول سجل في كل اتجاه |
| `MSG` | `0x02` | `u8 recordType \|\| u8 flags \|\| [ES(32) if flags&0x01] \|\| varbytes envelope` | بعد AUTH المتبادل |
| `ACK` | `0x03` | `u8 recordType \|\| ackPayload(17)` = `targetMessageId(16) \|\| u8 status` | |
| `CLOSE` | `0x04` | `u8 recordType \|\| u16 errorCode(BE) \|\| varbytes reasonText` | |

`MSG.flags`: البِت `0x01` = `EPOCH_START` (يُرفق `epochSecret` بـ 32 بايت في نهاية ترويسة السجل). باقي البتات محفوظة = `0`.

### 6.2 سجل AUTH (أول سجل في كل اتجاه)

```
AUTH = 0x01 || varbytes(peerId) || Ed25519.sign( SHA-256(TH) || peerIdBytes ) || timestampMs(i64 BE)
```
* `peerIdBytes` = بايتات ASCII لـ `"nexus:peer:..."` (61 بايت نموذجيًا).
* **MUST**: الطرفان يرسلان AUTH قبل أي `MSG`. الجلسة قبل اكتمال التبادل = "non-authenticated".
* في حالة non-authenticated، يُسمح فقط بـ `PING`/`PONG` (إطارات نصّية) و`CLOSE`.

### 6.3 ترتيب التبادل

```
initiator (A, client)                responder (B, server)
      |  HELLO (0x10, plaintext)  ------------> |
      | <-------------- WELCOME (0x11, plaintext) |
      | ======= DATA: seq=0, AUTH (kAB) =======> |
      | <====== DATA: seq=0, AUTH (kBA) ======== |
      | ======= DATA: seq=1, MSG ... (kAB) ====> |
      | <====== DATA: seq=1, MSG/ACK ... ======= |
```

### 6.4 سجل CLOSE

```
CLOSE = 0x04 || errorCode(u16 BE) || varbytes reasonText(UTF-8, قد يكون غائبًا)
```

---

## 7. مغلّف الرسالة (E2E Application Envelope)

مغلق داخل `MSG` record. التفصيل الكامل والمداولات الرقمية في [MESSAGING.md](MESSAGING.md).

```
envelope = u8 version(0x01) || id(16) || conversationId(16) || u8 type
        || i64 timestampMs || varbytes peerIdFrom || varbytes peerIdTo
        || varbytes payload || sig(64)
```

**بايتات التوقيع Canonical** (بلا `signature`):
```
version || id || conversationId || type || timestampMs || peerIdFrom || peerIdTo || payload
```
(نفس صيغة `MessageCodec.canonical`؛ `payload` في هذه البايتات هو **النص المشفَّر النهائي**).

### 7.1 أنواع الرسائل (MessageType)

| الاسم | القيمة | الحِمولة (payload plaintext) |
|---|---|---|
| `TEXT` | `0x01` | `varbytes` UTF-8 |
| `IMAGE` | `0x02` | محجوز (post-MVP chunking) |
| `VIDEO` | `0x03` | محجوز |
| `AUDIO` | `0x04` | محجوز |
| `FILE` | `0x05` | محجوز |
| `REACTION` | `0x06` | `targetMessageId(16) \|\| u8 reactionCode` (`0x01` = 👍) |
| `EDIT` | `0x07` | `targetMessageId(16) \|\| varbytes newText` |
| `DELETE` | `0x08` | `targetMessageId(16)` (16 بايت فقط) |
| `ACK` | `0x09` | `targetMessageId(16) \|\| u8 status` (`1`=DELIVERED, `2`=READ) |
| `TYPING` | `0x0A` | عنصر نائب، غير مُستخدَم في v1 |

`DeliveryStatus.ACK_DELIVERED = 1`، `DeliveryStatus.ACK_READ = 2`.

### 7.2 معرّف المحادثة (conversationId)

```
low, high = min(peerIdA, peerIdB), max(peerIdA, peerIdB)     # مقارنة نصية ASCII
conversationId = SHA-256( "nexus-conv-v1" || 0x00 || low || 0x00 || high )[0:16]
```
حتمي لأي زوج 1:1. المحادثات الجماعية: اشتقاق مختلف (post-MVP).

---

## 8. جدول مفاتيح المحادثة (Nexus Key Schedule v1)

التفصيل الكامل والمثال الرقمي في [MESSAGING.md](MESSAGING.md).

```
rootK = X25519( myX25519Private, peerX25519Public )          # ثابت-ثابت، لا يتغير
ES    = 32 بايت عشوائية                                      # سرّ الحقبة (epoch)
sk_0  = HKDF-SHA256( IKM = rootK || ES, salt = ∅(32 zeros), info = "nexus-chain-" || dir, L = 32 )
sk_{i+1} = HKDF-SHA256( IKM = sk_i, salt = ∅, info = "nexus-chain-v1", L = 32 )
nonce_i = i (u32 BE) || 0x00 × 8 ;  AAD_i = messageId || seq
dir = "nexus-chain-A-B"  إذا كان المُرسل هو مُبادِر المحادثة
dir = "nexus-chain-B-A"  خلاف ذلك
```
`ES` يُعاد تدويره عند كل جلسة نقل جديدة/إعادة اتصال (break-in recovery).
`ES` للحقبة الأولى = `0x00 × 32`.

---

## 9. الهوية والاكتشاف (Identity & Discovery)

| البند | القيمة |
|---|---|
| بذرة هوية | 32 بايت `SecureRandom` (Ed25519 seed = المفتاح الخاص) |
| `PeerID` | `"nexus:peer:"` + **50** حرف base36 `[0-9a-z]` من `SHA-256(edPub(32) || xPub(32))` |
| الطول الكلي | `11 + 50 = 61` بايت |
| `fingerprint` | أول 8 hex من `SHA-256(edPub)` |
| `safetyNumber` | 16 hex بتجميع `4-4-4-4` من `SHA-256(min(peerId) || max(peerId))` |
| اسم المستخدم | `^[a-z0-9][a-z0-9_]{2,23}$` (3–24)، `trim().lowercase()`، محجوزة: `nexus admin system root support help official moderator mod dev test anonymous unknown server nx` |
| النسخ الاحتياطي | `"nexus-backup-v1\n"` + base64url للـ blob (تفصيل IDENTITY.md) |
| دعوة | `"nexus://i/"` + base64url للـ blob (تفصيل IDENTITY.md) |
| NSD | نوع `_nexus._tcp.`، اسم المثيل = PeerID، TXT: `pid`, `fp`(8 hex), `v`="1" |

**قاعدة الهوية**: اسم المستخدم **تسمية عرض فقط**، وليس هوية. الهوية = `PeerID` مربوط بالمفاتيح وبالتوقيعات في كل دعوة وكل `AUTH` record.

---

## 10. الطابور والتسليم للأوفلاين (Store-and-Forward)

* **لا خوادم**. الرسائل الموجهة لأقران غير متصلين تُحفظ في طابور **على جهاز المُرسل**.
* إعادة المحاولة: backoff أُسّي `1s, 2s, 4s, 8s, 16s, 32s, 64s, 128s, 300s (cap)` + jitter.
* التسليم عند إعادة الاتصال. لا تُضمَّن رسالة في أكثر من طابور، ولا تُنسخ لأطراف ثالثة.
* المستلم **MUST** يزيل التكرار بـ `messageId` (ذاكرة bounded، ~20,000 عنصر).
* الترتيب: ترتيب كليّ لكل محادثة **غير مضمون** عبر عمليات إعادة الاتصال (تفصيل MESSAGING.md §9).

---

## 11. ملاحظات المطابقة مع الشيفرة (Code Conformance)

| البند | الشيفرة (`android/core`) | ملاحظة |
|---|---|---|
| `Handshake.transcript` | تضيف `0x00` فاصلًا بعد الـ domain | موثّق حرفيًا في §5.4 |
| `Handshake.deriveTransportKeys` | WIP، لا تُنتج `M` ولا `kAB/kBA` كما §5.5–5.6 | §5.5–5.6 هو المرجع المعياري |
| `MessageCodec.canonical` | `writeString/writeBytes` بادئات varint | موثّق في MESSAGING.md |
| `MessageCodec.conversationIdFor` | `0x00 || low || 0x00 || high` | موثّق حرفيًا في §7.2 |
| `Ratchet.deriveChain` | `salt = ByteArray(0)` → SHA-256 sized zeros | موثّق في MESSAGING.md |
| `MessageCodec.decode` | يرفض `unknown message type` | قاعدة التجاهل في §12 سابقة |
| `FrameHeader.type` | يرمي على نوع غير معروف | قاعدة التجاهل في §4.4 سابقة |

---

## 12. التوافق والإصدارات (Versioning)

1. **بايت الإصدار** `0x01` = `NEXUS-PROTOCOL v1`. سلسلة التطبيق: `nexus-protocol/1`.
2. **MUST**: أنواع الإطارات/السجلات/الرسائل غير المعروفة **تُهمَل** (skip) ولا تُعدّ قاتلة.
3. **MUST**: إصدار رئيسي غير متوافق → `CLOSE` مع سبب واضح.
4. يجب تثبيت مفتاح التوقيع (signing key) في وثائق الإصدار. إصدارات التطبيق: Semantic Versioning.

---

## 13. مثال مرجعي كامل (Reference Vector)

من `tests` التوليدية (مطابَق مع الشيفرة بايت ببايت — انظر IDENTITY.md/CONNECTION.md/MESSAGING.md للمداولات):

| الكمية | القيمة |
|---|---|
| `peerIdA` | `nexus:peer:11vtcuqhuuxo65mc4gb2z2iy9rxotgrznjcug1fowjrq6c0yy0` |
| `peerIdB` | `nexus:peer:4wjogthw2211h2wtrll1wi7oaq19hyg1ul6hvkb7z0pemtwoja` |
| `fingerprintA` | `b3ff05ad` |
| `safetyNumber` | `fb3d 663f bef7 6e49` |
| `conversationId` | `e2f550b6cce3202ee4cb8b5191ced6ef` |
| `TH` | `e872f7f61d77499794f82cd2783d29c3f6297f0668085c0462f8732f99cabbcf` |
| `M` | `a31fa04ea44ee3b8069f432924e49873eb29dcfcbc235998564e53f39b7acb42` |
| `kAB` | `199eda49f1bb2f98ec818df6fc82fa9cbdb2298fa940cbe4554cb817af6bfadd` |
| `kBA` | `bf2d5c1b7c91886bcb4b73a219e9094bb6a742994bb4da4350bbf8e115df7314` |
| `rootK` | `3108a340586f39b0f4d9fd057286a57d41952bb4e55a9ba71fa236c2134d9446` |
| `sk₀(A→B, epoch1)` | `8bfe2e9b58e26f1c65a158d32df1a8a3d3ddbde071b957275876a2c01b156b00` |
| `sk₁(A→B)` | `bf19dab67e992bcfe87afa46796d0511869b105a911c2a6be05ca75999988f71` |

---

## 14. الوثائق المرافقة

| الوثيقة | المحتوى |
|---|---|
| [IDENTITY.md](IDENTITY.md) | توليد المفاتيح، ترميز PeerID، أسماء المستخدمين، قبو النسخ الاحتياطي، صيغة الدعوة، أرقام الأمان |
| [CONNECTION.md](CONNECTION.md) | الإطارات، TCP، المصافحة الكاملة، اشتقاق المفاتيح، AUTH، seq/replay، الحالات، NSD |
| [MESSAGING.md](MESSAGING.md) | المغلّف، الأنواع، اشتقاق conversationId، جدول المفاتيح بالمثال الرقمي، ACK، الطابور، الترتيب |
| [SECURITY.md](SECURITY.md) | الحزمة التشفيرية، نموذج التهديدات، معالجة المفاتيح، القيود المعروفة |
| [DISCOVERY.md](DISCOVERY.md) | NSD، تجربة الدعوة، الإدخال اليدوي، خطة DHT (phase 2) |