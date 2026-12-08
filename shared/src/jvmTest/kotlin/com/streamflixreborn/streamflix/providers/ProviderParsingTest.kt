package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.extractors.LamovieExtractor
import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.Base64
import kotlin.test.*

class ProviderParsingTest {
    @Test fun inertiaPropsAreReadWithoutLosingSignedEmbedParameters() {
        val props = JSONObject().put("embedUrl", "https://player.test/embed/1?token=a&expires=123")
        val doc = Jsoup.parse("<div id=app></div>")
        doc.selectFirst("#app")!!.attr("data-page", JSONObject().put("props", props).toString())
        assertEquals(props.getString("embedUrl"), AnimeUnityProvider.pageProps(doc.html()).getString("embedUrl"))
    }

    @Test fun aniworldCardsKeepTitlesAndResolveImagesAndAlphabetLinks() {
        val doc = Jsoup.parse("""
            <a class=v2-poster href=/anime/example><span class=v2-poster__title title="Example"><span>1.</span>Example</span><img src=/cover.jpg></a>
            <a href=/anime/example>Example duplicate</a><a href=/anime/another>Another</a>
            <a href=/anime/example/staffel-1/episode-1>Episode</a>
        """, AniWorldProvider.baseUrl)
        val shows = AniWorldProvider.parseShows(doc)
        assertEquals(listOf("example", "another"), shows.map { it.id })
        assertEquals("Example", shows.first().title)
        assertEquals("https://aniworld.to/cover.jpg", shows.first().poster)
    }

    @Test fun aniworldEpisodeRowsCanNavigateWithOnclickInsteadOfAnchors() {
        val doc = Jsoup.parse("""<table><tr class=episode-row onclick="window.location='/anime/example/staffel-2/episode-12'"><td><strong class=episode-title-ger>Episode title</strong></td></tr></table>""")
        val episodes = AniWorldProvider.parseEpisodes(doc)
        assertEquals("example/staffel-2/episode-12", episodes.single().id)
        assertEquals(12, episodes.single().number)
    }

    @Test fun aniworldServerButtonsPreserveLanguageAndRedirectToken() {
        val doc = Jsoup.parse("""<button data-play-url="/r?t=signed%2Btoken" data-link-id=42 data-provider-name=VOE data-language-label="Deutsch Synchron"></button>""")
        val server = AniWorldProvider.parseServers(doc).single()
        assertEquals("https://aniworld.to/r?t=signed%2Btoken", server.src)
        assertTrue(server.name.contains("Deutsch"))
    }

    @Test fun frenchStreamUnwrapsSignedEnvelopeAndLeavesOtherHostsAlone() {
        val target = "https://kokoflix.lol/voe_go.php?id=video&lang=fr"
        val inner = Base64.getEncoder().encodeToString(target.toByteArray())
        val envelope = Base64.getUrlEncoder().withoutPadding().encodeToString("url:$inner|voe|123|signature".toByteArray())
        assertEquals(target, FrenchStreamProvider.unwrapProtectedUrl("https://fsprotect.link/protect/embed.php?t=$envelope"))
        assertEquals(target, FrenchStreamProvider.unwrapProtectedUrl(target))
        assertEquals("https://fsprotect.link/?t=invalid", FrenchStreamProvider.unwrapProtectedUrl("https://fsprotect.link/?t=invalid"))
    }

    @Test fun wiflixOpaqueTokensGoToPlayerApiWithoutRot13() {
        val script = "var _a=[94,79,89,94,86,89,75,70,94],_m=42,_in=3310,_mu=207;"
        val fields = WiflixProvider.playerFields("fx1_example", script)
        assertEquals("fx1_example", fields["v"])
        assertEquals("test", fields["k"])
        assertEquals("6789dce0", fields["s"])
    }

    @Test fun lamovieSelectsPlaybackGrantRatherThanCaptionFile() {
        val source = "https://cdn.test/master.m3u8?pg=signed&token=token"
        val credential = "a".repeat(64)
        val doc = Jsoup.parse("""
            <script>window.xvsPlayback=XVSPlaybackGuard.create({"credential":"$credential","url":"$source"});</script>
            <script>eval(function(p,a,c,k,e,d){return p}('sources:[{file:window.xvsPlayback.url}],tracks:[{file:"https://cdn.test/sub.vtt",label:"Italian"}]',36,1,''.split('|')))</script>
        """)
        val video = LamovieExtractor().parseVideo(doc, "https://vimeos.net/embed-video.html")
        assertEquals(source, video.source)
        assertEquals(credential, video.headers?.get("X-XVS-Playback"))
        assertEquals("https://cdn.test/sub.vtt", video.subtitles.single().file)
    }

    @Test fun laCartoonsReadsAllMirrorsAndResolvesProtocolRelativeFrames() {
        val doc = Jsoup.parse("""<iframe src=""></iframe><iframe src="//ok.ru/videoembed/123"></iframe><iframe src="https://ok.ru/videoembed/123"></iframe><iframe src="/player/456"></iframe>""")
        val servers = LaCartoonsProvider.parseServers(doc, "https://www.lacartoons.com/episode/1")
        assertEquals(listOf("https://ok.ru/videoembed/123", "https://www.lacartoons.com/player/456"), servers.map { it.src })
    }
}
