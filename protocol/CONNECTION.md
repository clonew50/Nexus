# NEXUS CONNECTION — طبقة النقل والجلسة (Normative)

> الحالة: معيارية. الإصدار: `0x01` / `nexus-protocol/1`. المراجع البرمجية: `network.nexus.core.proto.Frames`, `Noise`, `Message`, `Ratchet`.
> **الأطراف**: الطرف الذي يبدأ اتصال TCP = **initiator = client = "A"**؛ الطرف الذي يستمع = **responder = server = "B"**.
> كلاهما يعمل بنفس الشيفرة (ندّ لندّ symmetric): لا توجد بنية خادم دائمة.

---

## 1. طبقة الإطار (Frame Format)

### 1.1 الرأس — 6 بايتات

```
 0        1        2        3        4                  8 (استمرار الحِمل إلى payloadLength)
┌────────┬────────┬────────┬────────┬──────────────────┬───────────────────────────┐
│ 0x4E   │ 0x58   │ 0x01   │ type   │ payloadLength u32 BE │ payload …             │
│ 'N'    │ 'X'    │ version│        │                      │                         │
└────────┴────────┴────────┴────────┴──────────────────┴───────────────────────────┘
```

| الحقل | الحجم | الثابت / القاعدة |
|---|---|---|
| `magic` | 2 | `0x4E 0x58` (`Wire.MAGIC_0 = 0x4E`, `Wire.MAGIC_1 = 0x58`) |
| `version` | 1 | `0x01` (`Wire.VERSION`) |
| `type` | 1 | `FrameType.id` |
| `payloadLength` | 4 | `u32` BE، `0 … 0x1000000` |
| `payload` | `payloadLength` | حمولة معتمدة على النوع |

`Wire.HEADER_SIZE = 6`، `Wire.MAX_PAYLOAD = 16 shl 20 = 0x1000000 = 16,777,216`.

### 1.2 FrameType

| النوع | القيمة | الحِمل | بعد المصافحة؟ |AEAD؟ |
|---|---|---|---|---|
| `HELLO` | `0x10` | 137 بايت (§3.1) | لا | لا |
| `WELCOME` | `0x11` | 169 بايت (§3.2) | لا | لا |
| `PING` | `0x12` | صفر | لا | لا |
| `PONG` | `0x13` | صفر | لا | لا |
| `DATA` | `0x20` | `seq(4) ‖ ct‖tag` | **نعم** | **نعم** |
| `CLOSE` | `0x2F` | نص UTF-8 للسبب | لا | لا |

### 1.3 قارب الترميز (`Frame.encode`)

```
out = magic || u8(version) || u8(type.id) || u32(payload.size) || payload
MUST: payload.size <= MAX_PAYLOAD    (وإلا "frame payload too large")
headerBytes() = نفس الـ 6 بايتات الأولى بلا الحِمل  # تُستخدم كـ AAD (§5)
```

### 1.4 فك الترميز والرفض

| الشرط | النتيجة |
|---|---|
| `size < 6` | `ProtocolException("header too short")` |
| `magic ≠ 0x4E 0x58` | `ProtocolException("bad magic")` |
| `version ≠ 0x01` | `ProtocolException("unsupported protocol version <v>")` |
| `type ∉ FrameType` | `ProtocolException("unknown frame type 0x<hex>")` |
| `payloadLength > 0x1000000` | رفض (قبل التخصيص) |
| بايتات ناقصة عند القراءة | `EOFException`/فشل اتصال |

**MUST**: يُرسل `CLOSE` بسبب ثم يُغلق المقبس.
**MUST**: بعد N مخالفة متتالية من نفس الطرف، يُطبَّق backoff قبل أي إعادة محاولة (§10.4).

---

## 2. سلوك TCP

* **النقل**: TCP فقط. بلا UDP، بلا QUIC، بلا STUN/TURN في v1.
* **الربط**: initiator `connect(host, port)` → responder `accept()`.
* **الإطارات**: تُقرأ بتسلسل: 6 بايت رأس ثم `payloadLength` بايت. لا يوجد framing آخر.
* **الاتجاه**: كامل الازدواج (full-duplex). كل اتجاه له `seq` مستقل ومفتاح AEAD مستقل.
* **الإغلاق**: `CLOSE` ثم `FIN` نظيف. لا يُعاد استخدام مقبس لجلسة جديدة (جلسة جديدة = مصافحة جديدة كاملًا).
* **لا تسلسل TLS**: TCP خام. كل التشفير في طبقات البروتوكول.

---

## 3. المصافحة (Handshake) — Noise XX-inspired

```
A = initiator (client)                     B = responder (server)
        │                                        │
        │──── HELLO  (0x10, plaintext, 137B) ────▶│   أ: eph_A, st_A, ts, sig_A
        │                                        │        st_A = X25519 طويل الأمد
        │◀─── WELCOME (0x11, plaintext, 169B) ────│   ب: eph_B, st_B, ts, echo(eph_A), sig_B
        │                                        │
        │     ── اشتقاق: TH → M → kAB/kBA ──     │
        │                                        │
        │══ DATA seq=0 AUTH (kAB, dir=0x00) ════▶│   أ تُعرّف نفسها (PeerID_A + توقيع)
        │◀═ DATA seq=0 AUTH (kBA, dir=0x01) ═════│   ب تُعرّف نفسها (PeerID_B + توقيع)
        │                                        │
        │══ DATA seq=1 MSG  (kAB) ══════════════▶│   ✅ الجلسة "authenticated"
        │◀═ DATA seq=1 MSG/ACK (kBA) ════════════│
        │                                        │
        │◀─ PING (0x12) / PONG (0x13) ───────────│   keepalive نصّي صريح في أي وقت
```

قبل اكتمال تبادل AUTH: **`PING`/`PONG` فقط** (و`CLOSE`).

### 3.1 HELLO — 137 بايت (initiator → responder)

| الإزاحة | الحقل | الحجم | القاعدة |
|---|---|---|---|
| 0 | `version` | 1 | `0x01` |
| 1 | `ephemeralX25519Public` | 32 | جديد لكل جلسة (`X25519KeyPairGenerator`) |
| 33 | `staticX25519Public` | 32 | مفتاح المُعرِّف طويل الأمد |
| 65 | `timestampMs` | 8 | `i64` BE |
| 73 | `signature` | 64 | Ed25519 |

**مجال توقيع HELLO** (`helloSignBytes`, 74 بايت):
```
0x10 || version(1) || ephemeralX25519Public(32) || staticX25519Public(32) || timestampMs(8)
```
التحقق: `verifyHello(fields, clientEd25519PublicKey)` = `ed25519Verify(pub, helloSignBytes(...), signature)`.

### 3.2 WELCOME — 169 بايت (responder → initiator)

| الإزاحة | الحقل | الحجم | القاعدة |
|---|---|---|---|
| 0 | `version` | 1 | `0x01` |
| 1 | `serverEphemeralX25519Public` | 32 | |
| 33 | `serverStaticX25519Public` | 32 | |
| 65 | `timestampMs` | 8 | `i64` BE |
| 73 | `clientEphemeralX25519Public` | 32 | **صدى** إلزامي للمفتاح المؤقت للعميل |
| 105 | `signature` | 64 | Ed25519 |

**مجال توقيع WELCOME** (`welcomeSignBytes`, 107 بايت):
```
0x11 || version(1) || serverEphemeralX25519Public(32) || serverStaticX25519Public(32)
     || clientEphemeralX25519Public(32) || timestampMs(8)
```

### 3.3 التحقق من أطراف المصافحة (MUST)

1. `version == 0x01`، بلا بايتات زائدة (`remaining() == 0`).
2. توقيع Ed25519 صحيح مقابل المفتاح العام **المتوقّع** للطرف الآخر.
3. `echo(clientEphemeral) == ephemeralX25519Public` الذي أرسله المُبادِر.
4. `|now − timestampMs| ≤ 15 min` (كلا الاتجاهين).

أي فشل → `HandshakeError` → `CLOSE` + قطع.

---

## 4. اشتقاق المفاتيح (Key Derivation) — كل مدخل مُسمّى

### 4.1 تجزئة النص (Transcript)

```
TH = SHA-256( VERSION(1) || DOMAIN(18) || 0x00(1) || HELLO(137) || WELCOME(169) )
     └─ 0x01     └─ "nexus-handshake-v1"  └─ فاصل  └─ الحِمل الكامل كما أُرسل (raw)
```
* `DOMAIN = "nexus-handshake-v1"` (18 بايت ASCII).
* `HELLO`/`WELCOME` = **الحِمل الكامل الموقَّع كما خرج على السلك** (`parseHello().raw`).
* إجمالي مدخل التجزئة: `1 + 18 + 1 + 137 + 169 = 326` بايت.

### 4.2 السر الرئيسي (Master Secret)

```
M = HKDF-SHA256(
      IKM  = X25519(ee) || X25519(es) || X25519(se)      # 96 بايت (3 × 32)
      salt = TH                                           # 32 بايت
      info = "nexus session v1"                           # 16 بايت
      L    = 32 )
```
| التفاعل | الطرفان | التعريف |
|---|---|---|
| `ee` | initiator ↔ responder | `X25519(initiatorEphemeralPriv, responderEphemeralPub)` |
| `es` | initiator-ephemeral × responder-static | `X25519(initiatorEphemeralPriv, responderStaticPub)` |
| `se` | initiator-static × responder-ephemeral | `X25519(initiatorStaticPriv, responderEphemeralPub)` |

**MUST**: كلا الجانبين يشتقّان نفس `M` (مُتحقَّق منه في §12).

### 4.3 مفاتيح النقل

```
(kAB, kBA) = HKDF-SHA256(
      IKM  = M                                            # 32 بايت
      salt = TH                                           # 32 بايت (نفس تجزئة النص)
      info = "nexus session v1 transport"                 # 26 بايت
      L    = 64 )
kAB = output[0:32]      # initiator → responder
kBA = output[32:64]     # responder → initiator
```

| الدور | يُرسل بـ | يستقبل بـ |
|---|---|---|
| initiator (client, A) | `kAB` | `kBA` |
| responder (server, B) | `kBA` | `kAB` |

---

## 5. سجلات AEAD (Session Records)

### 5.1 بنية حِمل DATA

```
DATA payload = seq(u32 BE) || ciphertext || tag(16)
```

| الحقل | الحجم | القاعدة |
|---|---|---|
| `seq` | 4 | `u32` BE، يبدأ `0`، تزايد صارم +1 |
| ciphertext | `n` | `ChaCha20Poly1305` |
| tag | 16 | Poly1305 (`TAG_BITS = 128`) |

### 5.2 الوسائط

```
nonce (12) = seq(4 BE) || 0x00 × 8
AAD  (11)  = frameHeader(6) || seq(4) || directionByte(1)
key        = kAB إذا directionByte = 0x00 (client→server)
            kBA إذا directionByte = 0x01 (server→client)
```
`frameHeader` = الـ 6 بايتات الحقيقية للإطار الحالي (تشمل `payloadLength` الفعلي) → يربط التشفير بالإطار على السلك.

### 5.3 قواعد seq (MUST)

* `0` لأول سجل في كل اتجاه.
* تزايد **بمقدار واحد بالضبط**؛ لا فراغ، لا تراجع.
* `seq` معاد (replay) أو خارج التسلسل → `REPLAY_DETECTED` + قطع فوري.

### 5.4 أنواع السجلات (recordType)

| recordType | القيمة | السجل الصريح |
|---|---|---|
| `AUTH` | `0x01` | `0x01 ‖ varbytes peerId ‖ sig(64) ‖ i64 timestampMs` |
| `MSG` | `0x02` | `0x02 ‖ u8 flags ‖ [ES(32) if flags&0x01] ‖ varbytes envelope` |
| `ACK` | `0x03` | `0x03 ‖ ackPayload(17)` |
| `CLOSE` | `0x04` | `0x04 ‖ u16 errorCode(BE) ‖ varbytes reasonText` |

`MSG.flags`: `0x01` = `EPOCH_START` (يُرفق `epochSecret` بـ 32 بايت). باقي البتات = 0.

### 5.5 سجل AUTH وتبادله

```
AUTH plaintext = 0x01 || varbytes(peerId) || Ed25519.sign( SHA-256(TH) || peerIdBytes ) || i64 timestampMs
```

* **MUST**: أول سجل DATA في كل اتجاه (`seq = 0`) هو `AUTH`.
* **MUST**: الطرفان يرسلان AUTH قبل أي `MSG`. الجلسة قبل اكتمال التبادل = non-authenticated.
* **MUST**: non-authenticated ⇒ `PING`/`PONG` فقط (+`CLOSE`).
* التحقق: (أ) توقيع AUTH مقابل مفتاح Ed25519 للمُعرّف المعلن؛ (ب) `PeerID` المُعلن يطابق مفتاح X25519 الساكن الذي ظهر في HELLO/WELCOME؛ (ج) clamp الساعة على `timestampMs`.
* بعد اكتمال التبادل المتبادل ⇒ الحالة `AUTHENTICATED`.

### 5.6 سجل CLOSE

```
CLOSE plaintext = 0x04 || errorCode(u16 BE) || varbytes reasonText(UTF-8, قد يكون غائبًا)
```
رموز الأخطاء (§10.3). إطار `CLOSE` (`0x2F`) خاطي (غير AEAD) حمولته سبب نصّي.

---

## 6. PING / PONG (Keepalive)

* `PING` (`0x12`) / `PONG` (`0x13`): **حِمل صفر** دائمًا.
* نصّية صريحة (خارج AEAD) — لا تكشف أكثر من وجودها.
* **MUST**: كل طرف يُجيب على `PING` بـ `PONG`.
* الفترة الموصى بها: ping كل ~30 s في الخمول؛ مهلة خمول 120 s ⇒ `IDLE_TIMEOUT`.
* مسموح قبل المصافحة وبعدها (قبل AUTH هو الاستخدام الأساسي).

---

## 7. حالات الاتصال (Connection States)

```
                 ┌──────────────────────────────────────────────┐
                 │                                              │
                 ▼                                              │
            ┌─────────┐  TCP connect   ┌─────────────┐  HELLO→WELCOME  ┌──────────────┐
   (start)─▶│  IDLE   │───────────────▶│ CONNECTING  │────────────────▶│ HANDSHAKING  │
            └─────────┘                └─────────────┘                 └──────┬───────┘
                 ▲                        │  fail/timeout                     │ TH,M,keys
                 │                        ▼                                   ▼
                 │                   ┌─────────┐                       ┌──────────────┐
                 │                   │ CLOSING │                       │   AUTHING    │
                 │                   └────┬────┘                       └──────┬───────┘
                 │                        │  CLOSE sent/recv, drain         │ AUTH↔AUTH
                 │                        ▼                                  ▼
                 │                   ┌─────────┐                      ┌────────────────┐
                 └───────────────────│  IDLE   │◀─────────────────────│ AUTHENTICATED  │
                      (reset/backoff)└─────────┘   CLOSE / teardown   └───────┬────────┘
                                                                              │ MSG/ACK
                                                              epoch rotation ─┘ (عند reconnect)
```

| الحالة | المعنى | المسموح |
|---|---|---|
| `IDLE` | لا مقبس | — |
| `CONNECTING` | TCP قيد الإestablishment | — |
| `HANDSHAKING` | بين `connect` واكتمال HELLO/WELCOME والتحقق | HELLO, WELCOME, PING, PONG, CLOSE |
| `AUTHING` | بين اكتمال المفاتيح واكتمال تبادل AUTH المتبادل | AUTH, PING, PONG, CLOSE |
| `AUTHENTICATED` | AUTH متبادل متحقّق | MSG, ACK, AUTH(closing), CLOSE, PING, PONG |
| `CLOSING` | CLOSE أُرسل/استُلم، تصريف المتبقي | CLOSE |

> ملاحظة مطابقة: `Handshake` في الشيفرة لا يحمل آلة حالات؛ هذه جدول Lean يوحّد المصطلحات للمنفّذين.

---

## 8. تسجيل NSD (Network Service Discovery)

### 8.1 الإعلان (Responder / كل جهاز)

| البند | القيمة |
|---|---|
| نوع الخدمة | `_nexus._tcp.` |
| اسم المثيل (`service name`) | **PeerID الكامل** (`nexus:peer:…`, 61 حرفًا) |
| TXT `pid` | نفس الـ PeerID |
| TXT `fp` | بصمة Ed25519 (8 hex) |
| TXT `v` | `"1"` |

### 8.2 الاكتشاف والربط (Initiator)

1. اكتشاف `_nexus._tcp.` → قائمة أسماء مثيلات.
2. `resolve()` → `host`/`port`.
3. TCP connect → مصافحة → **MUST**: يتحقق AUTH من أن `PeerID` المعلن يطابق مفتاح X25519 الساكن + توقيع Ed25519.
4. عدم المطابقة ⇒ `CLOSE(0x0001)`.

**MUST**: NSD لا يُعدّ قناة موثوقة بذاته ( spoofable محليًا)؛ المصافحة تُثبت الهوية.

---

## 9. إعادة الاتصال وتدوير الحقبة (Epoch Rotation)

* كل جلسة نقل جديدة ( reconnect ) ⇒ مصافحة جديدة ⇒ `TH`, `M`, `kAB`, `BA` جديدة، و`seq` يبدأ من 0.
* **MUST**: عند كل جلسة جديدة، الطرف الذي يبدأ حقبة جديدة يولّد `ES = random(32)` ويرسله في ترويسة أول `MSG` (`flags & 0x01`).
* **MUST**: على الأقران إعادة اشتقاق سلاسل المفاتيح من `rootK || ES` الجديدة (§MESSAGING §4).
* break-in recovery = «naturally ratchet» يُعاد مزجه في الجذرة عند كل reconnect.

---

## 10. المغادرة والإغلاق (Close Semantics)

### 10.1 رموز الأخطاء (errorCode، u16 BE)

| الرمز | الاسم | المعنى |
|---|---|---|
| `0x0000` | `NORMAL` | إغلاق طبيعي |
| `0x0001` | `PEER_ID_MISMATCH` | PeerID المعلن لا يطابق المفاتيح |
| `0x0002` | `HANDSHAKE_FAIL` | فشل HELLO/WELCOME |
| `0x0003` | `IDLE_TIMEOUT` | لا حركة |
| `0x0004` | `REPLAY_DETECTED` | seq معاد/خارج التسلسل |
| `0x0005` | `PROTOCOL_VIOLATION` | مخالفة عامة (magic/version/type) |
| `0x0006` | `AEAD_FAIL` | فشل تحقق ChaCha20Poly1305 |
| `0x0007` | `AUTH_FAIL` | فشل تحقق AUTH |
| `0x0008` | `UNSUPPORTED_VERSION` | إصدار غير متوافق |
| `0x0009` | `INTERNAL` | خطأ داخلي |

### 10.2 التسلسل

1. إرسال `CLOSE` (إطار `0x2F`، سبب نصّي) — أو سجل `CLOSE` (`0x04`) إن كانت الجلسة وثيقة.
2. التوقف عن إرسال سجلات جديدة.
3. `FIN` على TCP.
4. العودة إلى `IDLE`.

### 10.3 السلوك عند الأخطاء

| الحادثة | الاستجابة |
|---|---|
| magic/version خاطئ | `CLOSE(0x0005)` + قطع |
| نوع إطار غير معروف | تجاهل + تخطّي الحِمل (MUST NOT قاتل) |
| نوع سجل غير معروف | تجاهل (seq ما زال يُحرَّك) |
| فشل AEAD | `CLOSE(0x0006)` + قطع |
| `MsgType` غير معروف | تجاهل الرسالة (نسخة الشيفرة ترفض؛ القاعدة المعيارية: تجاهل) |
| انحراف ساعة > 15 دقيقة | `CLOSE(0x0002)` |
| خمول | `CLOSE(0x0003)` |

### 10.4 Backoff

1s, 2s, 4s, 8s, 16s, 32s, 64s, 128s, ثم سقف 300 s، مع jitter عشوائي. تُصفَّر السلسلة بعد نجاح مصافحة كاملة.

---

## 11. المهلات (Timeouts)

| المهلة | القيمة الموصى بها |
|---|---|
| اتصال TCP | 10 s |
| HELLO → WELCOME | 15 s |
| WELCOME → AUTH المتبادل | 15 s |
| خمول (بعد AUTH) | 120 s |
| استجابة PONG | 10 s |
| إجمالي الجلسة | بلا حدّ أقصى صارم (تطبيقي) |

---

## 12. مداولة رقمية كاملة (Full Worked Example)

قيم اختبارية حتمية (انظر IDENTITY.md): A = `peerIdA`, B = `peerIdB`؛ `ts = 1735689600000` = `0x000001941f297c00`.

| العنصر | القيمة |
|---|---|
| `ephemeralX25519Public_A` | `179fb09368c6fe2105a3ac93598a7f8bedfbbc6a8b39b82fc2865992866669 1d` |
| `staticX25519Public_A` | `37ef3c93437524fca23b0d5b45ee15c52d0f069995357b00c5dbd29cc6b75d 1e` |
| `serverEphemeralX25519Public_B` | `8e687f470d062b36424e7019befbfd37acc67568ea47cc819d4e6b1fdbcbdc 1d` |
| `serverStaticX25519Public_B` | `32c15f78973b9b6a319a0869731cee9cd27829c0945fc12009196c6819a7ae 76` |

### HELLO على السلك (137 بايت)

```text
01179fb09368c6fe2105a3ac93598a7f8bedfbbc6a8b39b82fc2865992866669
1d37ef3c93437524fca23b0d5b45ee15c52d0f069995357b00c5dbd29cc6b75d
1e000001941f297c00c0f44901fa5d0049f7eff6e5a96a938472350e8320e4d3
ba49144efef31d1df3a6184c377975ad0ec63733d55fbb70f4eac2cf5fb6ea8d
d064aed8dd62a5730f
```
(تفكيك: `01` ‖ eph(32) ‖ static(32) ‖ `000001941f297c00` ‖ sig(64).)

### WELCOME على السلك (169 بايت)

```text
118e687f470d062b36424e7019befbfd37acc67568ea47cc819d4e6b1fdbcbdc
1d32c15f78973b9b6a319a0869731cee9cd27829c0945fc12009196c6819a7ae
76000001941f297c00179fb09368c6fe2105a3ac93598a7f8bedfbbc6a8b39b8
2fc28659928666691d1e45bf3e32504c6200839e78d9027b484075e5706fe1ce
b523f7c0b12d11fc26e6677fc48174dd2972babff652f5460091dae5bfc1aaa3
b260f1854f9e31ee06
```

### الاشتقاق

```
ee = f9a6e46b88035ddb20b000d5d6e81774d1bd1899f975e6a8913c90cad8f64e05
es = f5cba58babaf7f08aea05ae12753162197b56ff82d34d3f40cbc5a7ac0112931
se = f537ef999de405e654e68c57ebc79c39d3d6933345f2914d9f4d06af813add1b
IKM = ee || es || se   (96 بايت)

TH = e872f7f61d77499794f82cd2783d29c3f6297f0668085c0462f8732f99cabbcf
M  = a31fa04ea44ee3b8069f432924e49873eb29dcfcbc235998564e53f39b7acb42
kAB = 199eda49f1bb2f98ec818df6fc82fa9cbdb2298fa940cbe4554cb817af6bfadd
kBA = bf2d5c1b7c91886bcb4b73a219e9094bb6a742994bb4da4350bbf8e115df7314
```
تحقق متقاطع: `TH` و`M` متطابقان من منظور الطرفين (`XCHECK_M_match = true`).

### أول DATA كامل على السلك — AUTH من A

```
frameHeader = 4e580120 0000009b        # magic, ver, DATA(0x20), len=155
seq         = 00000000
direction   = 00                       # client→server ⇒ kAB
nonce       = 000000000000000000000000 # seq || 8 zeros
AAD         = 4e5801200000009b 00000000 00
```

الإطار الكامل (163 بايت):

```text
4e5801200000009b000000001b6f9ca8cbda4a5c45960b53775db93f3155f4ab
90e71ebbe731bb6b7b7b18bd675d2992ccf62ad971945e5a35c2ee56f1a9c6b5
3f58314ade9892ea8933451b37a8b13eb5e21e06bbc125a114021ff4a46c586e
b3f3d79987ed688038c133838c94491ba9b3a6005d0db52ae01f86a1bdc4158c
d6c4a1e77dbf9b84ab877e5172f4878e8a68b53f5fe22a6508968741cf8e7968
76d23e
```

فكّه بإرجاع `AUTH` الصريح (135 بايت):
```
01 3d <61 بايت peerIdA> <64 بايت توقيع> 000001941f297c00
```
أول إطارين للخادم هما `WELCOME` (169 بايت، نصّي) ثم `DATA/AUTH` (163 بايت)؛ الأخير يستخدم `kBA` و `direction=01`.

### PING / CLOSE كنصّ صريح

```text
PING frame  : 4e580112 00000000                  # type 0x12, len 0
CLOSE frame : 4e58012f 00000011 68616e647368616b652074696d656f7574   # سبب 17 بايت
```