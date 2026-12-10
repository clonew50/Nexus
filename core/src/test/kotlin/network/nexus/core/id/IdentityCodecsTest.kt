package network.nexus.core.id

import network.nexus.core.proto.MessageCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityCodecsTest {

    @Test
    fun `peer id format and derivation`() {
        val secrets = IdentityFactory.create("ali2009")
        val peerId = secrets.identity.peerId
        assertTrue(PeerId.isValid(peerId))
        val body = peerId.substring(PeerId.PREFIX.length)
        assertTrue(body.all { it.isDigit() || it in 'a'..'z' })
        assertEquals(50, body.length)
        assertEquals(8, PeerId.shortOf(peerId).length)
        assertNotNull(PeerId.rawBytesOf(peerId))
        assertArrayEquals(PeerId.rawBytesOf(peerId), PeerId.rawBytesOf(peerId))
        assertTrue(peerId.all { it.isDigit() || it in 'a'..'z' || it == ':' })
    }

    @Test
    fun `peer id rejects malformed values`() {
        assertFalse(PeerId.isValid("nexus:peer:short"))
        assertFalse(PeerId.isValid("other:peer:" + "a".repeat(50)))
        assertFalse(PeerId.isValid("nexus:peer:" + "a".repeat(49)))
        assertFalse(PeerId.isValid("nexus:peer:" + "a".repeat(50).replaceFirst('a', 'A')))
        assertNull(PeerId.rawBytesOf("nope"))
    }

    @Test
    fun `safety number is symmetric`() {
        val a = IdentityFactory.create(null).identity.peerId
        val b = IdentityFactory.create(null).identity.peerId
        assertEquals(PeerId.safetyNumber(a, b), PeerId.safetyNumber(b, a))
        assertFalse(PeerId.safetyNumber(a, b) == PeerId.safetyNumber(a, a))
        assertEquals(16 + 3, PeerId.safetyNumber(a, b).length)
    }

    @Test
    fun `username policy`() {
        assertEquals("ali2009", Username.normalize("Ali2009 "))
        assertEquals(null, Username.normalize("ab"))
        assertEquals(null, Username.normalize("bad!name"))
        assertEquals(null, Username.normalize("_leading"))
        assertEquals(null, Username.normalize("a".repeat(25)))
        assertEquals(null, Username.normalize("admin"))
        assertTrue(Username.isReserved("NEXUS"))
    }

    @Test
    fun `invites roundtrip and detect tampering`() {
        val secrets = IdentityFactory.create("ali2009")
        val invite = InviteCodec.fromIdentity(secrets.identity, secrets::sign, timestamp = 1_700_000_000_000L)
        val decoded = InviteCodec.decode(InviteCodec.encodeToString(invite))
        assertEquals(invite.peerId, decoded.peerId)
        assertEquals("ali2009", decoded.username)
        assertTrue(decoded.verify())

        val tampered = InviteCodec.encodeToString(invite)
            .toCharArray()
            .also { it[it.size - 4] = if (it[it.size - 4] == 'A') 'B' else 'A' }
            .concatToString()
        var rejected = false
        try {
            InviteCodec.decode(tampered)
        } catch (_: InviteException) {
            rejected = true
        }
        assertTrue("tampered invite must be rejected", rejected)

        val forged = Invite(
            1, secrets.identity.peerId, "ali2009",
            secrets.identity.ed25519PublicKey,
            secrets.identity.x25519PublicKey,
            invite.timestamp,
            ByteArray(64),
        )
        assertFalse(forged.verify())
    }

    @Test
    fun `backup vault export and import roundtrip`() {
        val secrets = IdentityFactory.create("ali2009", nowMillis = 42L)
        val password = "CorrectHorse42!".toCharArray()
        val armored = BackupVault.export(secrets, "ali2009", password, iterations = 2_048)
        assertTrue(armored.startsWith(BackupVault.ARMOR_HEADER))

        val restored = BackupVault.import(password, armored)
        assertEquals(secrets.identity.peerId, restored.peerId)
        assertEquals("ali2009", restored.username)
        assertEquals(42L, restored.createdAt)
        assertArrayEquals(secrets.ed25519Seed, restored.ed25519Seed)
        assertArrayEquals(secrets.x25519PrivateKey, restored.x25519PrivateKey)
    }

    @Test(expected = BackupException::class)
    fun `backup rejects wrong password`() {
        val secrets = IdentityFactory.create("ali2009")
        val armored = BackupVault.export(secrets, "ali2009", "right-one".toCharArray(), iterations = 2_048)
        BackupVault.import("wrong-one".toCharArray(), armored)
    }

    @Test
    fun `message conversation id symmetry`() {
        val a = "nexus:peer:" + "a".repeat(50)
        val b = "nexus:peer:" + "b".repeat(50)
        assertArrayEquals(MessageCodec.conversationIdFor(a, b), MessageCodec.conversationIdFor(b, a))
        assertEquals(16, MessageCodec.conversationIdFor(a, b).size)
        assertFalse(MessageCodec.conversationIdFor(a, b).contentEquals(MessageCodec.conversationIdFor(a, a)))
    }

    @Test
    fun `invites cannot be silently downgraded`() {
        val secrets = IdentityFactory.create(null)
        val invite = InviteCodec.fromIdentity(secrets.identity, secrets::sign)
        val bytes = InviteCodec.encode(invite).copyOf().also { array ->
            array[1] = (array[1].toInt() + 1).toByte() // flip ed public key byte
        }
        var failed = false
        try {
            InviteCodec.decodeBytes(bytes)
        } catch (_: InviteException) {
            failed = true
        }
        assertTrue("invite with mutated key must fail", failed)
    }
}