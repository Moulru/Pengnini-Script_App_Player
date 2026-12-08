package com.pengnini.app.data.forum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolverTest {
    /** rule34video(KVS) 영상 페이지에서 잘라 낸 실제 구조. 제목에 'preview'가 들어 있는 점에 주의. */
    private val kvsPage = """
        <html><head><title>Violet's scene 16.2 (preview)</title></head><body>
        <a href="https://rule34video.com/video/4762739/other/"><video src="https://rule34video.com/get_file/51/15b06d155c74bbcd42dba25e09c13d83/4762000/4762739/4762739_preview.mp4/"></video></a>
        <div class="fs-sheet__body vp-sheet__body" role="menu">
        <a class="tag_item tag_item_download vp-sheet__item" href="https://rule34video.com/get_file/54/9e1f/4768000/4768529/4768529_1080p.mp4/?v-acctoken=AAA&download=true&download_filename=violet-s-scene-16-2-preview_1080p.mp4" role="menuitem"><svg class="vp-ico"><path d="M11 3"/></svg>MP4 1080p<span class="vp-sheet__meta">16 MB</span></a>
        <a class="tag_item tag_item_download vp-sheet__item" href="https://rule34video.com/get_file/54/d167/4768000/4768529/4768529_720p.mp4/?v-acctoken=BBB&amp;download=true&amp;download_filename=violet-s-scene-16-2-preview_720p.mp4" role="menuitem">MP4 720p<span class="vp-sheet__meta">9 MB</span></a>
        <a class="tag_item tag_item_download vp-sheet__item" href="https://rule34video.com/get_file/54/aebf/4768000/4768529/4768529_360.mp4/?v-acctoken=CCC&download=true&download_filename=violet-s-scene-16-2-preview_360.mp4" role="menuitem">MP4 360p<span class="vp-sheet__meta">3 MB</span></a>
        </div></body></html>
    """.trimIndent()

    @Test
    fun kvsDownloadLinksWithQualityNameAndSize() {
        val list = Resolver.parseHtml(kvsPage, "https://rule34video.com/video/4768529/violet/")
        assertEquals(listOf(1080, 720, 360), list.map { it.quality })
        assertEquals("violet-s-scene-16-2-preview_1080p.mp4", list[0].name)
        assertTrue(list.all { it.kind == Resolver.Kind.VIDEO })
        assertTrue(list[0].url.contains("download=true"))
        // &amp; 는 풀려야 한다.
        assertFalse(list[1].url.contains("&amp;"))
        assertEquals(16L * 1024 * 1024, list[0].size)
        // 같은 영상의 해상도들은 한 묶음.
        assertEquals(1, list.map { it.group }.distinct().size)
        assertEquals("https://rule34video.com/video/4768529/violet/", list[0].referer)
    }

    @Test
    fun kvsFlashvarsWhenNoDownloadLinks() {
        val html = """
            <title>Some video</title>
            <script>var flashvars = { license_code: '${'$'}611881720187049',
              video_url: 'function/0/https://example.com/get_file/54/aebffdc13ab45d13128a4235263d060a/4768000/4768529/4768529_360.mp4/?v-acctoken=abc', video_url_text: '360p',
              video_alt_url: 'https://example.com/get_file/54/2023255028f6d30ab783f02f063c1d00/4768000/4768529/4768529_720p.mp4/', video_alt_url_text: '720p' };</script>
        """.trimIndent()
        val list = Resolver.parseHtml(html, "https://example.com/video/1/")
        assertEquals(listOf(720, 360), list.map { it.quality })
        // yt-dlp 와 같은 방식으로 복원한 주소.
        assertEquals(
            "https://example.com/get_file/54/833a425aafbfe53b6211c203ad106dd4/4768000/4768529/4768529_360.mp4/?v-acctoken=abc",
            list.first { it.quality == 360 }.url,
        )
        assertTrue(list.all { it.name.startsWith("Some video") })
    }

    @Test
    fun previewClipsAreIgnoredButOnlyByUrl() {
        val html = """<video src="https://cdn.example.com/v/123_preview.mp4"></video><source src="https://cdn.example.com/v/full_1080p.mp4" type="video/mp4">"""
        val list = Resolver.parseHtml(html, "https://example.com/watch/1")
        assertEquals(listOf("https://cdn.example.com/v/full_1080p.mp4"), list.map { it.url })
    }

    @Test
    fun ogVideoAndScriptUrls() {
        val og = """<meta property="og:video:secure_url" content="https://cdn.example.com/a/b/clip.mp4?x=1">"""
        assertEquals("https://cdn.example.com/a/b/clip.mp4?x=1", Resolver.parseHtml(og, "https://example.com/").single().url)
        val js = """<script>html5player.setVideoUrlHigh('https:\/\/cdn.example.com\/videos\/hq.mp4?e=1');</script>"""
        assertEquals("https://cdn.example.com/videos/hq.mp4?e=1", Resolver.parseHtml(js, "https://example.com/").single().url)
    }

    @Test
    fun kvsRealUrlLeavesPlainUrls() {
        assertEquals("https://a.b/c.mp4", Resolver.kvsRealUrl("https://a.b/c.mp4", "${'$'}123"))
    }

    @Test
    fun qualityAndKind() {
        assertEquals(1080, Resolver.quality("MP4 1080p"))
        assertEquals(360, Resolver.quality("4768529_360.mp4"))
        assertEquals(2160, Resolver.quality("movie 4K.mp4"))
        assertEquals(0, Resolver.quality("4768529.mp4"))
        assertEquals(Resolver.Kind.SCRIPT, Resolver.kindOf("a.funscript", null))
        assertEquals(Resolver.Kind.ARCHIVE, Resolver.kindOf("a.zip", null))
        assertEquals(Resolver.Kind.VIDEO, Resolver.kindOf("a.mkv", null))
        assertEquals(Resolver.Kind.OTHER, Resolver.kindOf("a.exe", "application/x-msdownload"))
    }
}
