# NEXUS IDENTITY — الهوية (Normative)

> الحالة: معيارية. الإصدار: `0x01` / `nexus-protocol/1`. المراجع البرمجية: `network.nexus.core.id.*`.

---

## 1. توليد المفاتيح (Key Generation)

### 1.1 الهوية التوقيعية (Ed25519)

```
ed25519Seed = SecureRandom(32)            # المفتاح الخاص = البذرة، 32 بايت
ed25519PublicKey = Ed25519.publicFromSeed(ed25519Seed)   # 32 بايت
```
`Ed25519Signer` يُهيَّأ مباشرة من البذرة (`Ed25519PrivateKeyParameters(seed)`); لا يوجد اشتقاق وسيط.

### 1.2 مفتاح الاتفاق طويل الأمد (X25519)

```
x25519PrivateKey = SecureRandom(32)       # 32 بايت خام
x25519PublicKey  = X25519.publicFromPrivate(x25519PrivateKey)   # 32 بايت
```
هذا المفتاح **يُعرّف ولا يُوقَّع** (`X25519KeyPair` = "identified, not signed"). ربطه بالهوية يتحقّق عبر `PeerID.derive(edPub, xPub)` في كل دعوة وكل توقيع.

### 1.3 ربط الاثنين

```
Identity = { peerId, username?, ed25519PublicKey, x25519PublicKey, createdAt }
IdentitySecrets = { identity, ed25519Seed, x25519PrivateKey }
```
`Identity.matches(other)` = تساوي `peerId` **و** مقارنة `constantTimeEquals` لمفتاحي Tumbler الأذين العامّين.

### 1.4 تخزين المفاتيح الخاصة (Keystore)

* **MUST**: بذرة Ed25519 تُلَّف بمفتاح AES-256-GCM لا يترك **Android Keystore** المدعوم بالعتاد.
* **MUST NOT**: لا تُكتب المفاتيح الخاصة في Room، ولا في السجلّات (logs)، ولا تُرسل عبر الشبكة.
* `IdentitySecrets.destroy()` يملأ البذرة والمفتاح الخاص بالأصفار بعد الاستخدام.

---

## 2. PeerID — الاشتقاق والترميز

### 2.1 الصيغة

```
PeerID = "nexus:peer:" || base36( SHA-256( edPub(32) || xPub(32) ) )
```
* البادئة `"nexus:peer:"` = **11** حرفًا. الجسم = **50** حرفًا base36. الطول الكلي = **61** بايت.
* أبجدية base36: `0123456789abcdefghijklmnopqrstuvwxyz` (أحرف صغيرة فقط).

### 2.2 خوارزمية base36 (`encodeBase36Fixed`)

```kotlin
value = BigInteger(1, digest)                 // 256-bit، موجب دائمًا
while (value > 0): digit = value % 36; value /= 36
result = reverse(digits).leftPad('0', 50)      // بطول ثابت 50
```
* **بطول ثابت**: كل قيمة أصغر تُكمَّل بالأصفار البادئة حتى 50 حرفًا.
* مثال على التكميل: `SHA-256(...) = 0x00…01` → جسم = `"00…01"` بطول 50 (49 صفرًا + `1`).

### 2.3 مداولة كاملة (Worked Example)

هذه **قيم اختبارية** مبنية اشتقاقيًا (وليست أسرارًا حقيقية):

```
ed25519Seed_A = SHA-256("nexus-spec-example-alice-ed25519-seed")
x25519PrivateKey_A = clamp(SHA-256("nexus-spec-example-alice-x25519-seed"))
   حيث clamp: k[0] &= 248 ; k[31] &= 127 ; k[31] |= 64
```

| الكمية | القيمة |
|---|---|
| `ed25519Seed_A` | `e15f2b3f57b9227a31c3f806d1751a94c74eac38cd99bb1326c706be70a919b` |
| `ed25519PublicKey_A` | `82390d7bfc86c7d24b6be883daeb4837ea11d5184d62b47cc49364ed2097ecb3` |
| `x25519PrivateKey_A` | `b8706a916eb788dd23df6e82a61ca88723013e272e7e8b122f54cd0edc9a226b` |
| `x25519PublicKey_A` | `37ef3c93437524fca23b0d5b45ee15c52d0f069995357b00c5dbd29cc6b75d1e` |

الخطوة التالية: `digest = SHA-256(edPub || xPub)` (مدخل 64 بايت):

```
material   = 82390d7bfc86c7d24b6be883daeb4837ea11d5184d62b47cc49364ed2097ecb3
             || 37ef3c93437524fca23b0d5b45ee15c52d0f069995357b00c5dbd29cc6b75d1e
digest     = 2a38b7d570e15cc98359108909343fe3114e3f0b4ed88676c08f3b673c3f74e8
base36(50) = 11vtcuqhuuxo65mc4gb2z2iy9rxotgrznjcug1fowjrq6c0yy0
PeerID_A   = nexus:peer:11vtcuqhuuxo65mc4gb2z2iy9rxotgrznjcug1fowjrq6c0yy0
```
تحقق: `|body| = 50` ✔، كل حرف ∈ `[0-9a-z]` ✔، `|PeerID| = 61` ✔، `PeerId.isValid` = `true` ✔.

النظير B:

| الكمية | القيمة |
|---|---|
| `ed25519PublicKey_B` | `4f2ac53ff01682d95b15a73886e6ad1c97ac3158d44f104d3d89a3ef4d620a80` |
| `x25519PublicKey_B` | `32c15f78973b9b6a319a0869731cee9cd27829c0945fc12009196c6819a7ae76` |
| `PeerID_B` | `nexus:peer:4wjogthw2211h2wtrll1wi7oaq19hyg1ul6hvkb7z0pemtwoja` |

### 2.4 التحقق والفكّ

```kotlin
isValid(v):  v.startsWith("nexus:peer:"), body.length == 50, كل بايت ∈ BASE36
rawBytesOf(v): BigInteger(body, 36) → 32 بايت (يزيل بايت الإشارة، يكمّل يسارًا)
shortOf(v):    body.take(8)                       // للعرض المختصر
requireValid(v): يرمي إذا مُنِع invariant
```

### 2.5 البصمة (Fingerprint)

```
fingerprint = first8hex( SHA-256(ed25519PublicKey) )      // 8 أحرف hex صغيرة
fingerprint_A = b3ff05ad
fingerprint_B = 4f79f3c9
```
تُستخدم في TXT record الخاص بـ NSD (`"fp"`) وفي واجهة المقارنة.

---

## 3. رقم الأمان (Safety Number)

```
list = sorted(peerIdA, peerIdB)                    // مقارنة نصية ASCII
safetyNumber = first16hex( SHA-256( list[0] || list[1] ) )   // بلا فواصل
display = "xxxx xxxx xxxx xxxx"                     // تجميع 4-4-4-4
```

مداولة:

```
sorted  = ["nexus:peer:11vtcuqhuuxo65mc4gb2z2iy9rxotgrznjcug1fowjrq6c0yy0",
           "nexus:peer:4wjogthw2211h2wtrll1wi7oaq19hyg1ul6hvkb7z0pemtwoja"]
معنonz  = list[0] || list[1]                     // 122 بايت ASCII
safetyNumber = fb3d 663f bef7 6e49
```

**MUST**: يتحقق المستخدمان من تطابق رقم الأمان عبر قناة خارج موثوقة (out-of-band) قبل اعتماد المحادثة سرّية ضد MIS.

---

## 4. اسم المستخدم (Username)

### 4.1 السياسة (`network.nexus.core.id.Username`)

```
MIN_LENGTH = 3 ; MAX_LENGTH = 24
REGEX      = ^[a-z0-9][a-z0-9_]{2,23}$
RESERVED   = { nexus, admin, system, root, support, help, official,
               moderator, mod, dev, test, anonymous, unknown, server, nx }

normalize(raw): raw.trim().lowercase() → REGEX → not in RESERVED
                (وإلا null)
```

| القاعدة | التفصيل |
|---|---|
| الطول | 3–24 حرفًا بعد التطبيع |
| البداية | `[a-z0-9]` فقط |
| البقية | `[a-z0-9_]` |
| التطبيع | trim + lowercase (حساسية حالة غير موجودة) |
| المحجوز | 15 اسمًا محجوزًا في طبقة التطبيق |

### 4.2 الهوية ≠ اسم المستخدم

* اسم المستخدم **تسمية عرض**؛ الهوية هي `PeerID`.
* كل دعوة تربط `username` بالمفاتيح وبـ `PeerID` بتوقيع Ed25519؛ وكل `AUTH` record يُعيد إثبات الربط.
* **انتحال الاسم/الاحتكار (squatting) غير مُحلّ** بلا سلطة تسمية مركزية. التخفيف: ربط `PeerID` في كل دعوة + توقيعات + تحقق خارج-النطاق. مرحلة DHT (phase 2) هي المسار المقصود لحلّها.

---

## 5. قبو النسخ الاحتياطي (BackupVault)

### 5.1 الشكل الدرعي (Armor)

```
nexus-backup-v1\n
<base64url blob, ملتفّ بأسطر 76 حرفًا>
```
`ARMOR_HEADER = "nexus-backup-v1"`. التلبيد الفوري ثم القاعدة 60 لتفكيك base64url.

### 5.2 بنية الـ Blob

| الإزاحة | الحقل | الحجم | القاعدة |
|---|---|---|---|
| 0 | `magic` | 4 | `0x4E 0x4B 0x31 0x00` = `"NK1\0"` |
| 4 | `version` | 1 | `0x01` |
| 5 | `pbkdf2Iterations` | 4 | `u32` BE، **`210000`** (`DEFAULT_ITERATIONS`) |
| 9 | `salt` | 16 | عشوائي |
| 25 | `nonce` | 12 | عشوائي |
| 37 | `sealed` | متغيّر | `ChaCha20Poly1305 ct || tag(16)` |

**اشتقاق المفتاح**:
```
key = PBKDF2-HMAC-SHA256( password = UTF-8 bytes, salt, iterations, dkLen = 32 )
```
**AAD**: `"nexus-backup-v1|" + iterations` كنص ASCII عشري (مثال: `nexus-backup-v1|210000`) — يربط الرأس بالنص المشفّر.
**MUST**: `iterations >= 10_000` عند التوريد، والاستيراد يرفض أي `version != 1` أو magic غير مطابق.
**Argon2id**: مخطّط لمرحلة لاحقة (انظر SECURITY.md §7).

### 5.3 النص الصريح الداخلي (TLV)

```
0x01 || varbytes ed25519Seed(32)
0x02 || varbytes x25519PrivateKey(32)
0x04 || varbytes peerId                      # "nexus:peer:…"
0x05 || varbytes username                    # قد يكون غائبًا
0x06 || u64 createdAt (8 بايت خام، BE)      # ليس varbytes
```
الوسم `0x03` **محجوز** (غير مستخدم في v1). أي وسم غير معروف → `BackupException("unknown tlv tag …")` (سلوك صارم في الملفات، بخلاف قاعدة تجاهل الأسلاك).

**MUST**: اكتمال السجل = وجود `0x01` و`0x02` و`0x04` بمقاسات 32/32/صالح.

### 5.4 حماية التخزين المحلي (`sealForLocalStorage`)

```
sealed = key(32) || nonce(12) || ChaCha20Poly1305(key, nonce, AAD = "nexus-local-v1", plaintext)
```
`openLocalStorage`: يرفض أي blob أصغر من `60` بايت (`44 + 16`). تُستخدم لتغليف الحُمولات قبل الكتابة في Room.

### 5.5 مداولة كاملة (Worked Example)

```
password  = "correct horse battery staple"        # UTF-8، بلا تطبيع NFC في الشيفرة
salt      = 11111111111111111111111111111111      # 16 بايت (اختباري)
nonce     = 222222222222222222222222              # 12 بايت (اختباري)
iterations= 210000
AAD       = "nexus-backup-v1|210000"
```

| المرحلة | القيمة |
|---|---|
| `key` (PBKDF2, 32) | `b4befed6dde6f6f41cd7e07fd8f82e905265aad5dcb63a3261b2693043f82eff` |
| `TLV plaintext` (146 بايت) | `0120e15f2b3f…be70a919b 0220b8706a91…c9a226b 043d6e65787573…7930 0505616c696365 000001941f297c00` |
| `blob` (199 بايت) | `4e4b3100 01 00033450 <salt 16> <nonce 12> <sealed 163>` |
| base64url الطول | 266 حرفًا → 4 أسطر بتلبيد 76 |

النص الدرعي الكامل:

```text
nexus-backup-v1
TksxAAEAAzRQERERERERERERERERERESIiIiIiIiIiIiIiIjXOL0OUjwwX-h9wXuzSUntPnYd_
8HfzihP7fCr9b2_Yp89QOl5efW8_Xc74n1dzswMHNBRZwVTs2OTmzW1vCeGl2Qm9n71Jm4vBXqWq
2l3o72orr1O4XM6YDlxRXiVkSfMaGIwTJb8cd9uF27_HaU7rOXD3N0RkP_5ToppE2_Wuk1Ak8lwW
bHY1bdaYVWTbjSNTS8ExUQQpJH_zV0k8biHiTw
```

الاستيراد يتحقق: `startsWith(ARMOR_HEADER)` → ينزع السطر الأول → ي fusion base64url → يفحص `magic`/`version` → يعيد اشتقاق `key` → يفكّ AEAD → يُحلّل TLV. أي فشل = `BackupException` برسالة محددة.

---

## 6. الدعوة (Invite)

### 6.1 URI والترميز

```
inviteURI = "nexus://i/" + base64url( encode(invite) )       # بلا حشو (=)
```

### 6.2 بنية الـ Blob

| الترتيب | الحقل | الحجم | القاعدة |
|---|---|---|---|
| 1 | `version` | 1 | `0x01` |
| 2 | `ed25519PublicKey` | 32 | |
| 3 | `x25519PublicKey` | 32 | |
| 4 | `peerId` | varbytes | `"nexus:peer:…"` |
| 5 | `username` | varbytes | قد يكون غائب (`0xFFFFFFFF`) |
| 6 | `timestampMs` | 8 | `u64` BE |
| 7 | `signature` | 64 | Ed25519 |

**بايتات التوقيع** = كل ما يسبق التوقيع (نفس `canonical`):
```
version || ed25519PublicKey || x25519PublicKey || peerId || username || timestampMs
```

**التحقق (`Invite.verify`)** (MUST، شرطان):
1. `ed25519Verify(ed25519PublicKey, canonicalSignBytes, signature)`.
2. `PeerId.derive(ed25519PublicKey, x25519PublicKey) == peerId` — يمنع خلط مفاتيح مع هوية أخرى.

**قابلية التوسعة**: قائمة النقل (`transports`) اختيارية (**MAY**). الوسم `0x03` محجوز لنقاط طرفية TCP (`host/port`) ويكون **فارغًا** في v1.0.

### 6.3 مداولة كاملة (Worked Example)

```
version=1, peerId=PeerID_A, username="alice", timestampMs=1735689600000
blob   = 205 بايت
base64url = 274 حرفًا
```

```text
nexus://i/AYI5DXv8hsfSS2vog9rrSDfqEdUYTWK0fMSTZO0gl-yzN-88k0N1JPyiOw1bRe4VxS0PBpmVNXsAxdv
SnMa3XR49bmV4dXM6cGVlcjoxMXZ0Y3VxaHV1eG82NW1jNGdiMnoyaXk5cnhvdGdyem5qY3VnMWZvd2pycTZjMHl5MA
VhbGljZQAAAZQfKXwAns_N-C93UJ_4c3JIpQcNPYzM6svNAjOaIzJua_2WtqydZLrkhfOvQjpr420ByJM1IuaiH_Sz
0GdHxxCH-9UQAA
```
(فكّ التلبيد لأغراض العرض فقط؛ URI الفعلي سطر واحد بلا أسطر.) التحقق: التوقيع ✔، والاشتقاق يطابق `PeerID_A` ✔.

---

## 7. نقاط الضعف المعروفة (Identity)

| الضعف | الأثر | التخفيف الحالي |
|---|---|---|
| انتحال اسم المستخدم / الاحتكار | لا يؤثر على الهوية، لكنه يخدع بصريًا | ربط `PeerID` + توقيعات + تحقق OOB؛ DHT لاحقًا |
| أول اتصال غير موثوق | لا سرّية إذا قُبل peer مزيّف | SafetyNumber إلزامي قبل الثقة |
| سرقة الجهاز الجذرية | كشف المفاتيح الخاصة (Keystore يمكن تجاوزه على أجهزة مكسورة) | لا يوجد حلّ برمجي؛ يفضّل الأجهزة سليمة |
| فقدان كلمة مرور القبو | فقدان دائم للهوية (لا استرداد مركزي) | تحذير صريح في الواجهة |
| `createdAt` في الدعوة غير موقّع بمعنى زمني | لا يمنع إعادة إرسال دعوة قديمة | التوقيع لا يشمل نفيْسًا؛ التحقق من `timestamp` في AUTH ي clamp الساعة |
| `Base64url` بلا حشو | تعارض بعض الماسحات | مقبول؛ URL-safe |
| عدم وجود revocation | هوية مسروقة تبقى صالحة | تدوير المفاتيح غير مدعوم في v1 |

---

## 8. ملخّص الثوابت

| الثابت | القيمة |
|---|---|
| `PeerId.PREFIX` | `nexus:peer:` |
| `PeerId.BODY_LENGTH` | `50` |
| `PeerId.SHORT_LENGTH` | `8` |
| `PeerId.BASE36` | `0123456789abcdefghijklmnopqrstuvwxyz` |
| `BackupVault.ARMOR_HEADER` | `nexus-backup-v1` |
| `BackupVault.DEFAULT_ITERATIONS` | `210_000` |
| backup `magic` | `4E 4B 31 00` |
| backup `version` | `1` |
| `InviteCodec.URI_PREFIX` | `nexus://i/` |
| `InviteCodec.V` | `1` |
| `LOCAL_AAD` | `nexus-local-v1` |
| `NexusCrypto.KEY_SIZE` | `32` |
| `NexusCrypto.NONCE_SIZE` | `12` |
| `NexusCrypto.TAG_BITS` | `128` |