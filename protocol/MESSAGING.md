# NEXUS MESSAGING — مغلّف الرسالة وجدول المفاتيح (Normative)

> الحالة: معيارية. الإصدار: `0x01` / `nexus-protocol/1`. المراجع البرمجية: `network.nexus.core.proto.Message`, `Ratchet`, `MessageCodec`.
> **الطبقة**: E2E. يعيش المغلّف داخل سجل `MSG` (`0x02`) المشفَّر بمفاتيح المحادثة (ChaCha20Poly1305)، والذي يعيش داخل سجل الجلسة المشفَّر بـ `kAB/kBA`.

---

## 1. مغلّف الرسالة (Envelope)

### 1.1 الصيغة الثنائية

```
envelope = u8 version || id(16) || conversationId(16) || u8 type || i64 timestampMs
        || varbytes peerIdFrom || varbytes peerIdTo || varbytes payload || sig(64)
```

### 1.2 جدول الحقول مع إزاحات البايتات

الإزاحات أدناه للحالة النموذجية (`peerIdFrom`/`peerIdTo` = 61 بايت ⇒ بادئة varint بطول 1، `payload` = 26 بايت):

| الإزاحة | الحقل | الحجم | القاعدة |
|---|---|---|---|
| 0 | `version` | 1 | `0x01` |
| 1 | `id` (messageId) | 16 | `randomBytes(16)`، فريد عالميًا |
| 17 | `conversationId` | 16 | §3 |
| 33 | `type` | 1 | `MessageType.id` (§2) |
| 34 | `timestampMs` | 8 | `i64` BE |
| 42 | `fromLen` | 1–5 | `varint` (LEB128) |
| 43 | `peerIdFrom` | `fromLen` | نص ASCII |
| 43+`fromLen` | `toLen` | 1–5 | `varint` |
| 44+`fromLen` | `peerIdTo` | `toLen` | نص ASCII |
| 44+`fromLen`+`toLen` | `payloadLen` | 1–5 | `varint` |
| 45+`fromLen`+`toLen` | `payload` | `payloadLen` | النص المشفَّر (§4) |
| 45+`fromLen`+`toLen`+`payloadLen` | `signature` | 64 | Ed25519 (§1.3) |

**الحجم الأدنى** (الحقول الثلاثة كلها `absent`) = `1+16+16+1+8+5+5+5+64 = 121` بايت.
**الحجم النموذجي** (peerId = 61 بايت ×2، payload = 26 بايت) = `42 + 62 + 62 + 27 + 64 = 257` بايت (مطابق لمثال §5.5).

### 1.3 بايتات التوقيع Canonical

```
canonical = version || id || conversationId || type || timestampMs
         || varbytes(peerIdFrom) || varbytes(peerIdTo) || varbytes(payload)
signature = Ed25519.sign(identityEd25519Seed, canonical)
envelope  = canonical || signature
```
**ترتيب إلزامي (MUST)**: (1) توليد `id`؛ (2) تشفير الحِمل بمفتاح السلسلة ⇒ `payload` = `ciphertext||tag`؛ (3) بناء `canonical` من `payload` **النهائي**؛ (4) التوقيع؛ (5) الإرسال.
**التحقق**: `Message.verify(edPub)` يتحقق من `canonical` المُستلَم **قبل** فك التشفير. بعد فك التشفير بالمفتاح، يجوز للمستلم إعادة التحقق من تماسك النص الصريح (SHOULD).

> ملاحظة أمنية: التوقيع يغطّي النص المشفَّر لا الصريح ⇒ لا يكشف المحتوى، لكنه يمنع التلاعب، ويربط المرسل/المستلم/الحِمل/الوقت.

---

## 2. أنواع الرسائل (MessageType)

| النوع | القيمة | الحِمل (بعد فك التشفير) | الحالة |
|---|---|---|---|
| `TEXT` | `0x01` | `varbytes` UTF-8 | مُنفَّذ |
| `IMAGE` | `0x02` | محجوز (تقطيع §10) | post-MVP |
| `VIDEO` | `0x03` | محجوز | post-MVP |
| `AUDIO` | `0x04` | محجوز | post-MVP |
| `FILE` | `0x05` | محجوز | post-MVP |
| `REACTION` | `0x06` | `targetMessageId(16) ‖ u8 reactionCode` | مُنفَّذ |
| `EDIT` | `0x07` | `targetMessageId(16) ‖ varbytes newText(UTF-8)` | مُنفَّذ |
| `DELETE` | `0x08` | `targetMessageId(16)` (16 بايت فقط) | مُنفَّذ |
| `ACK` | `0x09` | `targetMessageId(16) ‖ u8 status` | مُنفَّذ |
| `TYPING` | `0x0A` | نائب (placeholder) | غير مستخدم في v1 |

### 2.1 القيم المساندة

```
DeliveryStatus.ACK_DELIVERED = 1      # "DELIVERED"
DeliveryStatus.ACK_READ      = 2      # "READ"
reactionCode 0x01 = 👍 (like / thumbs up)
```

### 2.2 دوال الحمولة

| الدالة | البناء |
|---|---|
| `ackPayload(targetId, status)` | `targetId(16) ‖ status(1)` → 17 بايت |
| `parseAck(payload)` | `(id, status, [trailing])` — يرفض إذا `< 17` |
| `reactionPayload(targetId, code)` | `targetId(16) ‖ code(1)` → 17 بايت |
| `editPayload(targetId, newText)` | `targetId(16) ‖ varbytes(newText)` |
| `deletePayload(targetId)` | `targetId.copyOf()` → 16 بايت |

---

## 3. معرّف المحادثة (conversationId)

```
low  = min(peerIdA, peerIdB)     # مقارنة نصية ASCII
high = max(peerIdA, peerIdB)
conversationId = SHA-256( "nexus-conv-v1" || 0x00 || low || 0x00 || high )[0:16]
```
* الفاصل `0x00` إلزامي (موجود في الشيفرة) — يمنع الغموض عند اتحاد الحدود.
* مدخل التجزئة = `13 + 1 + 61 + 1 + 61 = 137` بايت لنموذج PeerID.
* حتمي لزوج 1:1، ومتماثل الاتجاه. المجموعات: اشتقاق مختلف (post-MVP).

### مداولة

```
low  = nexus:peer:11vtcuqhuuxo65mc4gb2z2iy9rxotgrznjcug1fowjrq6c0yy0
high = nexus:peer:4wjogthw2211h2wtrll1wi7oaq19hyg1ul6hvkb7z0pemtwoja
conversationId = e2f550b6cce3202ee4cb8b5191ced6ef
```

---

## 4. جدول مفاتيح المحادثة (Nexus Key Schedule v1)

### 4.1 التعريفات

```
rootK = X25519( myX25519PrivateKey, peerX25519PublicKey )   # ثابت-ثابت، لا يتغير أبدًا
ES    = 32 بايت عشوائية                                     # سرّ الحقبة (epoch secret)
sk_0  = HKDF-SHA256( IKM = rootK || ES, salt = ∅→32 zeros,
                     info = "nexus-chain-" || dirTag, L = 32 )
sk_{i+1} = HKDF-SHA256( IKM = sk_i, salt = ∅, info = "nexus-chain-v1", L = 32 )
```
| الوسيط | القيمة |
|---|---|
| `IKM(sk_0)` | `rootK(32) ‖ ES(32)` = 64 بايت |
| `salt` | `ByteArray(0)` → SHA-256-sized zeros (32 بايت) — سلوك `hkdfSha256` الفعلي |
| `info` | `"nexus-chain-A-B"` (15) أو `"nexus-chain-B-A"` (15) |
| `info` (التقدّم) | `"nexus-chain-v1"` (14 بايت) |
| `L` | 32 |

`dirTag` = `"nexus-chain-A-B"` إذا كان المُرسل **مُبادِر** المحادثة (`selfIsInitiator`)، وإلا `"nexus-chain-B-A"`.
`ES` للحقبة الأولى = `0x00 × 32` (`sendEpoch = ByteArray(32)` في المُنشئ).

### 4.2 تشفير الرسالة الواحدة (v1 المُنفَّذ)

الجدول المعتمد في الإصدار 0.1.0-mvp يؤسّس مفتاح كل رسالة حتمياً من هُوية الطرفين،
حتى تُفكَّ رسائل الطابور بعد أي reconnect بلا حالة إضافية:

```
key    = HKDF-SHA256( IKM = rootK(32), salt = messageId(16), info = "nexus-msg-v1", L = 32 )
nonce  = random 12 bytes (تُحفظ مُتقدّمة في payload)
AAD    = conversationId(16) || messageId(16)                 # 32 بايت
payload = nonce(12) || ChaCha20-Poly1305_seal(key, nonce, AAD, plaintext)
```

`rootK = X25519( x25519Private_me , x25519Public_peer )` ثابت لكل زوج هويات.
التوقيع Ed25519 يُحسب على الرسالة بعد التشفير (يُصادق النص المشفّر والمرسل).

### 4.3 الخصائص


* **السرّية التقدمية**: كل رسالة لها مفتاح مستقل من `rootK` الثابت، وكشف مفتاح رسالة لا يكشف غيرها (عشوائية nonce لكل رسالة). الحاجة لسلاسل أحادية مع تدوير حقبة (`ConversationKeys` + Double Ratchet) مؤجّلة post-MVP وتُنفَّذ في `:core` بلا اعتماد التطبيق عليها بعد.
* **استعادة بعد الاختراق**: `rootK` ثابت لكل زوج؛ تدويره يتطلب تبادل هوية جديد — معلن كثغرة v1 المعروفة.
* **مزامنة الطابور**: الحتمية تجعل إعادة إرسال رسالة مؤجّلة بعد reconnect ممكنة بلا حالة خفيّة.

---

## 5. مداولة رقمية كاملة (Worked Example)

مدخلات: `rootK` من §5.1، الحقبة الأولى `ES = 0x00…` ثم حقبة ثانية `ES₁`؛ الرسالة #1 نصها `"مرحبا"` (UTF-8: `d985d8b1d8add8a8d8a7`، 10 بايت)، `messageId = bb3ccc435156d9bdf5d86d58828c1569`، `seq = 0`، الاتجاه A→B.

### 5.1 الجذرة

```
x25519Private_A = b8706a916eb788dd23df6e82a61ca88723013e272e7e8b122f54cd0edc9a226b
x25519Public_B  = 32c15f78973b9b6a319a0869731cee9cd27829c0945fc12009196c6819a7ae76
rootK = 3108a340586f39b0f4d9fd057286a57d41952bb4e55a9ba71fa236c2134d9446
       (متماثل من الطرفين: XCHECK_rootK_match = true)
```

### 5.2 الحقبة الأولى (ES = zeros)

```
IKM  = rootK || 0000000000000000000000000000000000000000000000000000000000000000
     = 3108a340586f39b0f4d9fd057286a57d41952bb4e55a9ba71fa236c2134d9446 00…00
info = "nexus-chain-A-B" (0x6e657875732d636861696e2d412d42)

sk_0 = a3c3a545d5f6942861162c4cf909e80a576727fb6d44581295274a91ff65dc00
sk_1 = HKDF(sk_0, ∅, "nexus-chain-v1", 32)
```
### 5.3 الحقبة الثانية (ES₁ عشوائية)

```
ES₁ = fb6af204154df69a9a62e6e8a079aef80d7cd132e4a5ffabcd880594e470fe8b
IKM  = rootK || ES₁  (64 بايت)

sk₀(epoch1, A→B) = 8bfe2e9b58e26f1c65a158d32df1a8a3d3ddbde071b957275876a2c01b156b00
sk₁(epoch1, A→B) = bf19dab67e992bcfe87afa46796d0511869b105a911c2a6be05ca75999988f71
sk₀(epoch1, B→A) = e641b5b19c2ad1d8e119ffd689df68dbf9b5e980c354b822e53cef5e1668215f
```

### 5.4 تشفير الرسالة #1 (حقبة 1، i=0)

```
key   = 8bfe2e9b58e26f1c65a158d32df1a8a3d3ddbde071b957275876a2c01b156b00
nonce = 00000000 0000000000000000            # i=0 || 8 zeros
AAD   = bb3ccc435156d9bdf5d86d58828c1569 || 00000000
plaintext = d985d8b1d8add8a8d8a7              # "مرحبا"
payload   = e78fc5493cbe66a5d160c916429be18c1021cd238393a46a6e23   # ct(10)||tag(16)
```

### 5.5 المغلّف الكامل (257 بايت)

```
canonical = 01                               # version
         || bb3ccc435156d9bdf5d86d58828c1569 # messageId
         || e2f550b6cce3202ee4cb8b5191ced6ef # conversationId
         || 01                               # type = TEXT
         || 000001941f297c7b                 # timestampMs
         || 3d <61 بايت peerIdA>             # varbytes from
         || 3d <61 بايت peerIdB>             # varbytes to
         || 1a e78fc5493cbe66a5d160c916429be18c1021cd238393a46a6e23  # varbytes payload
signature = Ed25519.sign(seedA, canonical)    # 64 بايت
```

على السلك (مغلّف كامل 257 بايت، `3d` = 61 بايت، `1a` = 26 بايت):

```text
01bb3ccc435156d9bdf5d86d58828c1569e2f550b6cce3202ee4cb8b5191ced6
ef01000001941f297c7b3d6e657875733a706565723a31317674637571687575
786f36356d63346762327a3269793972786f7467727a6e6a63756731666f776a
72713663307979303d6e657875733a706565723a34776a6f6774687732323131
68327774726c6c317769376f6171313968796731756c3668766b62377a307065
6d74776f6a611ae78fc5493cbe66a5d160c916429be18c1021cd238393a46a6e
2355ef4351c5e7773ca37612a852d98b6ccdc1fda37a96bd5d5a5b96a2f5477c
2162d4875a9477a288c9c04c28b609514b06cd08edb0848d59893a5fc4a7c76c
04
```
التحقق: التوقيع ✔؛ فكّ `payload` بـ `sk₀`/`nonce`/`AAD` يعيد `d985d8b1d8add8a8d8a7` ✔.

### 5.6 الرسالة #2 (i=1) — إثبات تقدّم السلسلة

```
key     = sk₁ = bf19dab67e992bcfe87afa46796d0511869b105a911c2a6be05ca75999988f71
nonce   = 00000001 0000000000000000
AAD     = <messageId₂> || 00000001        (seq=1)
payload = a35e1bceb87bbbb5670d92f5a774e3415f118000fe1c98d6b102
```

### 5.7 تغليف السجل (MSG record)

```
MSG plaintext = 02 01 <ES₁ (32)> || varbytes(envelope)      # flags bit0 = EPOCH_START
MSG plaintext (طول 293) → AEAD بـ kAB, seq=1, nonce=00000001||0…0
الإطار DATA الناتج = 321 بايت
```

---

## 6. دلالات ACK

### 6.1 مستويَان للإشعار

| المستوى | الشكل | ماذا يغطّي |
|---|---|---|
| **E2E (MSG type 9)** | داخل مغلّف موقَّع | `DELIVERED` / `READ` — دلالة على مستوى المحتوى |
| **النقل (سجل 0x03)** | داخل AEAD الجلسة | إشعار توصيل على مستوى الجلسة (سريع، بلا توقيع Ed25519) |

### 6.2 سجل ACK (0x03)

```
ACK plaintext = 03 || targetMessageId(16) || u8 status
```
مثال (`status = 1` = DELIVERED على `bb3ccc43…1569`):
```
03 bb3ccc435156d9bdf5d86d58828c1569 01        # 18 بايت
```

### 6.3 القواعد (MUST)

* يُرسل `ACK(DELIVERED)` عند استلام الرسالة **والتحقق من توقيعها**.
* يُرسل `ACK(READ)` عند فتح/قراءة المستخدم (اختياري، سياسة خصوصية).
* كل `ACK` يحمل `targetMessageId` ⇒ ربط مباشر بالطابور (§7).
* ACK معاد ⇒ تجاهل (idempotent).

---

## 7. الطابور والتسليم للأوفلاين (Store-and-Forward)

### 7.1 القواعد

* **لا خوادم**. الرسائل الموجهة لأقران غير متصلين تُحفظ في الطابور **على جهاز المُرسل** (Room محلي + `sealForLocalStorage`).
* لا تُنسخ الرسالة إلى طرف ثالث، ولا إلى طابور وسيط.
* عند reconnect ⇒ إعادة تشفير/إعادة إرسال (MUST: يبقى `messageId` كما هو — إعادة الاستخدام مقصودة للـ dedup).

### 7.2 جدول Backoff (أُسّي + jitter)

| المحاولة | التأخير الأساسي (s) | التأخير الفعلي |
|---|---|---|
| 1 | 1 | `1 × (1 + U(-0.25, 0.25))` |
| 2 | 2 | نفس القاعدة |
| 3 | 4 | " |
| 4 | 8 | " |
| 5 | 16 | " |
| 6 | 32 | " |
| 7 | 64 | " |
| 8 | 128 | " |
| ≥9 | 300 (سقف) | حتى النجاح أو الإلغاء |

`U(-0.25, 0.25)` = jitter موحّف، و`base = min(2^(n-1), 300)`.

### 7.3 حدود موصى بها

| البند | الحد |
|---|---|
| عمق الطابور لكل نظير | 1,000 رسالة |
| حجم الرسالة الواحدة | 64 KiB (تُقسَّم في post-MVP) |
| الاحتفاظ بالفشل النهائي | حتى إلغاء المستخدم (لا إسقاط صامت) |

---

## 8. إزالة التكرار (Deduplication)

* **MUST**: المستلم يزيل التكرار بـ `messageId` (16 بايت).
* ذاكرة مُقيَّدة: ~20,000 معرّف، استبدال LRU/حلقي.
* **MUST**: لا يُحتسب `ACK` مكرر، ولا يُعاد تشفير رسالة مُزاح تكرارها.
* عند إعادة الاتصال يُعاد إرسال الرسائل غير المُقِرَّة ⇒ المستلم يتجاهلها بالتكرار.

---

## 9. ضمانات الترتيب (Ordering Guarantees)

### ما هو **مضمون**

1. داخل اتجاه واحد في جلسة واحدة: ترتيب صارم بـ `seq` (TCP + قواعد §5.3 CONNECTION).
2. داخل اتجاه واحد في حقبة واحدة: ترتيب صارم بـ `i` (عدّاد السلسلة).
3. `messageId` فريد عالميًا ⇒ إمكانية الترتيب المنطقي من قبل الواجهة.
4. `timestampMs` (i64) موجود لكنه **إرشادي فقط**: ساعات الأجهزة غير موثوقة.

### ما هو **غير مضمون**

* **الترتيب الكليّ للمحادثة عبر عمليات إعادة الاتصال**: لأن كل reconnect ⇒ حقبة جديدة ⇒ `ES` جديد ⇒ سلاسل جديدة، وبالتالي لا ترتيب بين `sk_i[epoch n]` و `sk_j[epoch n+1]`.
* **الترتيب بين الاتجاهين** (A→B مقابل B→A): سلاسل مستقلّة.
* **الترتيب بين الرسائل التي أُعيد إرسالها** وأخرى جديدة (قد يتقدّم الجديد على المتqueue).

**استتباع تطبيقي**: الواجهة **MUST** تعرضها مرتّبة بـ `(timestampMs, messageId)` مع فهم أن هذا ترتيب أفقي، لا تسلسل زمني مضمون.

---

## 10. تقطيع الملفات الكبيرة (Reserved Design — post-MVP)

> **غير مُنفَّذ في v1**. التصميم المحجوز فقط (لا يُرسل في v1.0):

```text
FILE_CHUNK envelope (مقترح, v2):
   u8 version=1 || messageId(16) || conversationId(16) || u8 type=0x05
|| i64 timestampMs || from || to || varbytes chunkPayload || sig(64)
chunkPayload = u16 chunkIndex || u16 chunkCount || [32] fileSha256
             || u32 chunkOffset || varbytes chunkBytes   (256 KiB max)
```
قواعد محجوزة: (1) `messageId` مشترك لكل أجزاء الملف ⇒ dedup طبيعي؛ (2) إعادة إرسال الأجزاء المفقودة فقط؛ (3) الملف يُجمَّع بعد التحقق من `fileSha256`؛ (4) نفس `rootK/ES` للمحادثة.

---

## 11. الحدود والمقاسات (Limits)

| البند | القيمة |
|---|---|
| الحد الأقصى لحِمل الإطار | `0x1000000` (16 MiB، صارم) |
| الحد الأقصى للسجل داخل DATA | `0x1000000 − 4 − 16` |
| الحد الأقصى للمغلّف | موصى به 64 KiB |
| `peerIdFrom/To` | 61 بايت نموذجيًا، `varint` بادئة |
| `messageId` / `conversationId` | 16 بايت ثابت |
| `signature` | 64 بايت |
| nonce السلسلة | 12 بايت (`i(4) ‖ 0×8`) |
| AAD السلسلة | 20 بايت (`messageId ‖ seq`) |

---

## 12. حماية التخزين المحلي

```
sealedForStorage = key(32) || nonce(12) || ChaCha20Poly1305(key, nonce, "nexus-local-v1", plaintext)
open: يرفض إذا size < 60
```
تُستخدم للحُمولات في Room قبل كتابة القرص.