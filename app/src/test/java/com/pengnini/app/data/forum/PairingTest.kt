package com.pengnini.app.data.forum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private val topic = Forum.Topic(1, "My Post", "my-post", null, emptyList(), 0, 0, 0, "")

    private fun detail(scripts: List<String>, videos: List<Forum.VideoLink>) = Forum.Detail(
        topic, null, scripts.map { Forum.FileLink(it, "https://discuss.eroscripts.com/uploads/$it") }, emptyList(), videos, "",
    )

    private fun pd(name: String, id: String, group: String = "pd:$id", q: Int = 0) =
        Resolver.media("https://pixeldrain.com/api/file/$id?download", name, null, 100, group, "https://pixeldrain.com/l/list", quality = q)

    @Test
    fun singleScriptKeepsTopicTitleAndOffersAllQualities() {
        val link = Forum.VideoLink("Video", "https://rule34video.com/video/1/x/")
        val media = listOf(
            pd("x_720p.mp4", "a", group = "page:x", q = 720),
            pd("x_1080p.mp4", "b", group = "page:x", q = 1080),
        )
        val e = Pairing.build("My Post", detail(listOf("x.funscript", "x.roll.funscript"), listOf(link)), mapOf(link.url to LinkState.Found(media)))
        assertEquals(1, e.size)
        assertEquals("My Post", e[0].base)
        assertEquals("x.funscript", e[0].scripts.first().name)
        assertEquals(listOf(1080, 720), e[0].videos.map { it.media!!.quality })
    }

    /** pixeldrain 목록처럼 한 링크에 영상·스크립트가 번호별로 들어 있는 글. */
    @Test
    fun listWithNumberedVideosAndScriptsIsPairedByName() {
        val link = Forum.VideoLink("Pixeldrain", "https://pixeldrain.com/l/5DaReXtq")
        val media = listOf(
            pd("1 [AV1].funscript", "s1"), pd("1 [AV1].mp4", "v1"),
            pd("2 [AV1].funscript", "s2"), pd("2 [AV1].mp4", "v2"),
            pd("3 [AV1].funscript", "s3"), pd("3 [AV1].mp4", "v3"),
        )
        val e = Pairing.build("Fapland", detail(emptyList(), listOf(link)), mapOf(link.url to LinkState.Found(media)))
        assertEquals(3, e.size)
        for ((i, entry) in e.withIndex()) {
            val n = i + 1
            assertEquals("$n [AV1]", entry.base)
            assertEquals("$n [AV1].funscript", entry.scripts.single().name)
            assertEquals("$n [AV1].mp4", entry.videos.first().media!!.name)
        }
    }

    @Test
    fun separateLinksPairedByLabelThenOrder() {
        val a = Forum.VideoLink("Alpha scene", "https://example.com/a")
        val b = Forum.VideoLink("Beta scene", "https://example.com/b")
        val e = Pairing.build(
            "Pack",
            detail(listOf("Beta scene.funscript", "Alpha scene.funscript"), listOf(a, b)),
            mapOf(a.url to LinkState.Browser, b.url to LinkState.Resolving),
        )
        assertEquals(2, e.size)
        val beta = e.first { it.base == "Beta scene" }
        assertEquals(b.url, beta.videos.single().link.url)
        assertEquals(Pairing.Status.RESOLVING, beta.videos.single().status)
        val alpha = e.first { it.base == "Alpha scene" }
        assertEquals(Pairing.Status.BROWSER, alpha.videos.single().status)
    }

    @Test
    fun unnamedLinksPairInOrder() {
        val a = Forum.VideoLink("Mega", "https://mega.nz/file/a#k")
        val b = Forum.VideoLink("Mega", "https://mega.nz/file/b#k")
        val e = Pairing.build("Pack", detail(listOf("Part 1.funscript", "Part 2.funscript"), listOf(a, b)), emptyMap())
        assertEquals(listOf("Part 1", "Part 2"), e.map { it.base })
        assertEquals(listOf(a.url, b.url), e.map { it.videos.single().link.url })
    }

    @Test
    fun stemDropsAxisSuffix() {
        assertEquals("Scene", Pairing.stem("Scene.roll.funscript"))
        assertEquals("Scene", Pairing.stem("Scene.funscript"))
        assertTrue(Pairing.score(Pairing.tokens("Part 1"), Pairing.tokens("Part 2")) < 0.6)
    }
}
