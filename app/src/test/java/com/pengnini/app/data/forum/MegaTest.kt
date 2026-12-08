package com.pengnini.app.data.forum

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class MegaTest {
    @Test
    fun parsesLinkFormats() {
        val f = Mega.parse("https://mega.nz/file/235Q3ZwK#z5QFs4Lvqfun5y64uEUdvs0Q5Upo-RjcyyIAQY-exFk")!!
        assertEquals("235Q3ZwK", f.id)
        assertEquals(32, f.key.size)
        assertTrue(!f.folder)
        val d = Mega.parse("https://mega.nz/folder/63Ji0TAD#GsfBmWC3US5n63OsP-9f5A/folder/Tip00TrD")!!
        assertTrue(d.folder)
        assertEquals("63Ji0TAD", d.id)
        assertEquals("Tip00TrD", d.node)
        assertEquals(16, d.key.size)
        val old = Mega.parse("https://mega.nz/#!235Q3ZwK!z5QFs4Lvqfun5y64uEUdvs0Q5Upo-RjcyyIAQY-exFk")!!
        assertEquals("235Q3ZwK", old.id)
        assertNull(Mega.parse("https://mega.nz/"))
    }

    /** 실제 공개 파일의 속성 값(서버 응답)으로 이름 풀기. */
    @Test
    fun decryptsFileName() {
        val link = Mega.parse("https://mega.nz/file/235Q3ZwK#z5QFs4Lvqfun5y64uEUdvs0Q5Upo-RjcyyIAQY-exFk")!!
        val (aes, _) = Mega.fileKey(link.key)
        val at = "waGW_wuV0Mo7ffzw-JdKSDCo5-8SQv8l_8JHHlPBBIYh2qjF36Unh3SsSRz2mDLHe0Z3wr5CTeYRB1b9DAR-eigA2RMo7HzvircY2hmcyLrM129TpquMIjfoM7HbG4D3"
        assertEquals("Xenotake Toy Integration Mod v1.zip", Mega.attrName(at, aes))
        assertNull(Mega.attrName(at, ByteArray(16)))
    }

    /** 이어받기: 블록 중간 위치에서 시작해도 처음부터 푼 것과 같아야 한다. */
    @Test
    fun ctrResumeMatchesFromStart() {
        val link = Mega.parse("https://mega.nz/file/235Q3ZwK#z5QFs4Lvqfun5y64uEUdvs0Q5Upo-RjcyyIAQY-exFk")!!
        val (aes, iv) = Mega.fileKey(link.key)
        val plain = ByteArray(1000) { (it * 7 + 3).toByte() }
        val enc = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(aes, "AES"), IvParameterSpec(iv))
        }.doFinal(plain)
        val key = Mega.keyString(aes, iv)
        assertArrayEquals(plain, Mega.cipher(key, 0).doFinal(enc))
        for (off in listOf(16L, 37L, 512L, 999L)) {
            val part = Mega.cipher(key, off).doFinal(enc.copyOfRange(off.toInt(), enc.size))
            assertArrayEquals("offset $off", plain.copyOfRange(off.toInt(), plain.size), part)
        }
    }
}
