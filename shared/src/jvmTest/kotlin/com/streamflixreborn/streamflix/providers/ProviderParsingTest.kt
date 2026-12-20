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

    @Test fun wiflixObfuscatedPlayerKeyIsRebuiltFromRandomizedNames() {
        val script = "(function(){var _EP67=[92,79,102,63,39,47,17,79,15],_Vu31=[8,124,99,106,0,13,22,2,99,36,43,16,77,12,4,117,45,59],_hy93=_EP67.concat(_Vu31),_AM31=(-440+550),_sB53=(20649-739),_Yy50=(238^50),_cJ35=(701^692),_mQ34=(-663+738),_mN94=(typeof window===\"object\"&&typeof document===\"object\"&&document.documentElement&&typeof XMLHttpRequest!==\"undefined\"?0:7919),_um92=\"\";for(var i=0;i<_hy93.length;i++)_um92+=String.fromCharCode(_hy93[i]^(((_AM31+(i*_cJ35))&127)));var _Xa37=_um92.split(\"|\"),_pE87=_Xa37[0],_sJ51=_Xa37[1]||\"\";window._fx_k=_pE87;var _autoV=\"\",_tr=0,_trTs=0,_ev=[\"pointerdown\",\"mousedown\",\"touchstart\",\"keydown\",\"click\"];for(var j=0;j<_ev.length;j++){window.addEventListener(_ev[j],function(e){if(e&&e.isTrusted){_tr=5;_trTs=Date.now();}},true);}var _bot=false;try{if(navigator.webdriver||window._phantom||window.__nightmare||window.callPhantom||window._selenium||window.__webdriver_evaluate||window.__driver_evaluate||document.__webdriver_script_fn||window.domAutomation||window.domAutomationController)_bot=true;if(/HeadlessChrome|PhantomJS/i.test(navigator.userAgent||\"\"))_bot=true;if(navigator.userAgentData&&navigator.userAgentData.brands){for(var b=0;b<navigator.userAgentData.brands.length;b++){if(/Headless/i.test(navigator.userAgentData.brands[b].brand||\"\"))_bot=true;}}}catch(e){}function _Yr71(v,k){var s=v+\"|\"+k+\"|\"+_sJ51,h=(_sB53+_mN94)&0x7fffffff;for(var c=0;c<s.length;c++){var p1=(h*_Yy50)&0x7fffffff,p2=(s.charCodeAt(c)+((c%13)*_cJ35))&0x7fffffff;h=((p1^p2)+_mQ34)&0x7fffffff;}if(_bot)h=(h^0x5a5a5a)&0x7fffffff;return(\"00000000\"+h.toString(16)).slice(-8);}var _oOpen=XMLHttpRequest.prototype.open,_oSend=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.open=function(m,u){this._fxP=(typeof u===\"string\"&&u.indexOf(\"ajax_player.php\")!==-1);return _oOpen.apply(this,arguments);};XMLHttpRequest.prototype.send=function(body){if(this._fxP&&typeof body===\"string\"&&body.indexOf(\"v=\")!==-1&&body.indexOf(\"&s=\")===-1){var m=body.match(/(?:^|&)v=([^&]+)/);var vVal=m?decodeURIComponent(m[1]):\"\";var ok=0;if(!_autoV||_autoV===vVal){_autoV=vVal;ok=1;}else if(_tr>0||(Date.now()-_trTs)<1500){if(_tr>0)_tr--;ok=1;}if(_bot)ok=0;if(body.indexOf(\"&k=&\")!==-1)body=body.replace(\"&k=&\",\"&k=\"+encodeURIComponent(_pE87)+\"&\");body+=\"&s=\"+encodeURIComponent(_Yr71(vVal,_pE87))+\"&t=\"+ok;return _oSend.call(this,body);}return _oSend.apply(this,arguments);};})();"
        val fields = WiflixProvider.playerFields("fx1_example", script)
        assertEquals("28f6545b97420cac", fields["k"])
        assertEquals("5f1dd19a", fields["s"])
    }

    @Test fun kidrazHomeAndMovieAreReadFromTheRedesignedMarkup() {
        val home = Jsoup.parse("""
            <section class="rg" id="derniers"><div class="rg__tete"><h3 class="rg__titre etroit">Derniers ajouts</h3></div>
              <div class="c c1"><div class="c__cadre"><a class="aff" href="/d/b/z/1"><img src="https://img.test/w342/a.jpg"></a></div>
              <a class="c__titre" href="/d/b/z/1">Le Chat</a><span class="note"><span>2026</span><span>Animation</span></span></div></section>
            <section class="rg"><div class="rg__tete"><h3 class="rg__titre"><a class="rg__lien" href="/d/a/z/0">Acteurs en tendance</a></h3></div></section>
        """)
        val categories = KidrazProvider.parseHome(home)
        assertEquals(listOf("Derniers ajouts"), categories.map { it.name })
        val movie = categories.single().list.single() as com.streamflixreborn.streamflix.models.Movie
        assertEquals("/d/b/z/1", movie.id)
        assertEquals("2026", movie.released)

        val page = Jsoup.parse("""
            <p class="noms"><a href="/d/a/z/5">Bill Hader</a></p>
            <p class="genres"><a class="genre" href="/d/c/z/2/0">Animation</a><span class="genres__autres">Fantastique, Aventure</span></p>
            <h1 class="titre-lettres etroit">Le Chat</h1><p class="faits"><span>2026</span><span>1 h 48</span><span class="de">Un film de X</span></p>
            <a class="grande-affiche" href="x"><img src="https://img.test/p.jpg"></a><p class="resume__texte">Synopsis</p>
        """)
        val detail = KidrazProvider.parseMovie("/d/b/z/1", page)
        assertEquals("Le Chat", detail.title)
        assertEquals("2026", detail.released)
        assertEquals(108, detail.runtime)
        assertEquals("Animation|2", detail.genres.first().id)
        assertEquals(3, detail.genres.size)
        assertEquals("Bill Hader", detail.cast.single().name)
    }

    @Test fun vidzyReadsTheLiteralManifestUrl() {
        val html = """<script>var C="abc",SRC="https:\/\/u14.vidzy.org\/px\/abc\/master.m3u8",ST="https:\/\/u14.vidzy.org\/px\/abc\/stat";</script>"""
        assertEquals("https://u14.vidzy.org/px/abc/master.m3u8", com.streamflixreborn.streamflix.extractors.VidzyExtractor().plainSource(html))
    }

    @Test fun animesaturnReadsMp4FromAniunityEmbedConfig() {
        val page = """audios: {"dub":{"audio":"dub","duration":1440.085,"providers":[{"type":"r2","parts":[{"url":"https:\/\/media.aniunity.me\/215\/1\/dub\/video.mp4","duration":1440.085}]}],"subtitles":[],"poster":"https:\/\/play.aniunity.me\/m\/703\/poster.jpg?expires=1797802213\u0026signature=f9c7010d04f69841adb8f6e2b02059e7b9743ff05dba7de33bce4c39f8f1d3c3","expires":1797802213,"skip":{"intro":[551,640]}},"sub":{"audio":"sub","duration":1440.101,"providers":[{"type":"r2","parts":[{"url":"https:\/\/media.aniunity.me\/215\/1\/sub\/video.mp4","duration":1440.101}]}],"subtitles":[],"poster":"https:\/\/play.aniunity.me\/m\/701\/poster.jpg?expires=1797802213\u0026signature=5b442eaa304e9b511758fb9bbbf747dadb596dadeadcd467fda4a043f8e90dd1","expires":1797802213,"skip":{"intro":[551,640]}}}, start: "sub","""
        assertEquals("https://media.aniunity.me/215/1/dub/video.mp4", AnimeSaturnProvider.hvSource(page, "dub"))
        assertEquals("https://media.aniunity.me/215/1/sub/video.mp4", AnimeSaturnProvider.hvSource(page, null))
    }

    @Test fun kinokingReadsHomeCardsMovieMirrorsAndEpisodeLinks() {
        val home = Jsoup.parse("""
            <h2>Top Filme</h2>
            <div class="fav-data-source hero-slide" data-id="9" data-type="movie" data-title="Hero" data-img="x"></div>
            <div class="group/card fav-data-source" data-id="63977" data-type="movie" data-title="Panda Plan" data-img="https://image.tmdb.org/t/p/original/a.jpg" data-quality="HD"></div>
            <h2>Top Serien</h2>
            <div class="group/card fav-data-source" data-id="43703" data-type="series" data-title="Dark Item" data-img="https://image.tmdb.org/t/p/original/b.jpg"></div>
        """)
        val categories = KinokingProvider.parseHome(home)
        assertEquals(listOf("Top Filme", "Top Serien"), categories.map { it.name })
        assertEquals("movie.php?id=63977", (categories[0].list.single() as com.streamflixreborn.streamflix.models.Movie).id)
        assertEquals("series.php?id=43703", (categories[1].list.single() as com.streamflixreborn.streamflix.models.TvShow).id)

        val movie = Jsoup.parse("""<script>
            const SERVERS = [{"id":"a","name":"Server B1 (NY)","is_huhu_direct":false,"mirrors":["https://dood.yt/w/AAA"]},
            {"id":"b","name":"VOE (FILMO DE)","is_huhu_direct":false,"mirrors":["https://voe.sx/e/bbb?default_audio_language=de"]},
            {"id":"c","name":"Direct","is_huhu_direct":true,"mirrors":["https://dood.to/e/ccc"]},
            {"id":"d","name":"Backup","is_huhu_direct":false,"mirrors":["https://vidsync.xyz/embed/movie/1"]}];
        </script>""")
        assertEquals(listOf("https://voe.sx/e/bbb?default_audio_language=de", "https://dood.yt/w/AAA"),
            KinokingProvider.movieServers(movie).map { it.src })

        val series = Jsoup.parse("""<script>
            const allEpisodesData = [{"id":"5","season_number":"1","episode_number":"1","video_links":"https://voe.sx/e/xyz"},{"id":"6","season_number":"1","episode_number":"2","video_links":""}];
        </script>""")
        assertEquals(listOf("https://voe.sx/e/xyz"), KinokingProvider.episodeServers(series, "5").map { it.src })
        assertEquals(emptyList(), KinokingProvider.episodeServers(series, "6"))
    }

    @Test fun voiranimeReadsListingEpisodesAndChapterSources() {
        val listing = Jsoup.parse("""<div class="page-item-detail video"><div class="item-thumb"><a href="/anime/x/"><img src="/a-110x150.png" srcset="/a-110x150.png 110w, /a-460x630.png 460w"></a></div>
            <div class="post-title"><h3 class="h5"><a href="/anime/x/"> Tank Chair </a></h3></div><span class="score">4.6</span></div>""", "https://voiranime.cx/")
        val show = VoiranimeProvider.parseShows(listing).single()
        assertEquals("https://voiranime.cx/anime/x/", show.id)
        assertEquals("Tank Chair", show.title)
        assertEquals("https://voiranime.cx/a-460x630.png", show.poster)

        val page = Jsoup.parse("""<ul><li class="wp-manga-chapter"><a href="/anime/x/x-10-vostfr/">X - 10 VOSTFR - 10</a></li>
            <li class="wp-manga-chapter"><a href="/anime/x/x-09-vostfr/">X - 09 VOSTFR - 09</a></li></ul>""", "https://voiranime.cx/")
        assertEquals(listOf(9, 10), VoiranimeProvider.parseEpisodes(page).map { it.number })

        val player = Jsoup.parse("""<script>var thisChapterSources = {"LECTEUR VOE":"<iframe src=\"https:\/\/voe.sx\/e\/abc\" width=\"700\"><\/iframe>","LECTEUR Stape":"<iframe src=\"https:\/\/streamtape.com\/e\/def\"><\/iframe>"};
            var defaultSources = {};</script>""")
        assertEquals(listOf("https://voe.sx/e/abc", "https://streamtape.com/e/def"), VoiranimeProvider.parseServers(player).map { it.src })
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
